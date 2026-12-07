package com.example.philosopher_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Partie 4.2 : tests d'intégration. Cinq VRAIS microservices philosophes (cinq contextes Spring Boot,
 * cinq serveurs Tomcat sur des ports libres) dans la même JVM, qui se coordonnent par HTTP.
 * Seul Kafka est remplacé : chaque contexte reçoit un KafkaTemplate factice qui enregistre
 * les événements HUNGRY / EATING / DONE au lieu de les publier.
 *
 * Vérification de l'exclusion mutuelle pendant l'exécution : un thread observe en continu l'état
 * des nœuds. Quand deux voisins semblent manger ensemble, il relit i, puis j, puis i en moins de 5 ms.
 * Un philosophe pense au moins 10 ms entre deux repas : si i mange aux deux lectures, il a mangé
 * sans interruption, donc en même temps que j. Cela écarte les faux positifs dus au passage du jeton
 * entre deux lectures.
 */
class PhilosophersIntegrationTest {

    private static final int N = 5;
    private static final Pattern CLOCK = Pattern.compile("\"logicalClock\"\\s*:\\s*(\\d+)");

    private final AtomicReferenceArray<ConfigurableApplicationContext> nodes = new AtomicReferenceArray<>(N);
    private final ConcurrentLinkedQueue<String[]> events = new ConcurrentLinkedQueue<>();   // {clé, json}
    private int[] ports;
    private String peers;

    @BeforeEach
    void choosePorts() throws IOException {
        ports = new int[N];
        for (int i = 0; i < N; i++) {
            try (ServerSocket socket = new ServerSocket(0)) {
                ports[i] = socket.getLocalPort();
            }
        }
        peers = Arrays.stream(ports).mapToObj(p -> "http://localhost:" + p).collect(Collectors.joining(","));
    }

    @AfterEach
    void stopAll() {
        for (int i = 0; i < N; i++) {
            ConfigurableApplicationContext context = nodes.get(i);
            if (context != null && context.isActive()) {
                context.close();
            }
        }
    }

    // ------------------------------------------------------------------
    // Tests
    // ------------------------------------------------------------------

    @Test
    void cinqMicroservicesSeCoordonnentParHttpSansViolation() throws Exception {
        for (int i = 0; i < N; i++) {
            start(i);
        }
        int[] before = meals();
        SafetyMonitor monitor = new SafetyMonitor();
        Thread.sleep(8000);
        monitor.stop();
        int[] after = meals();

        System.out.printf("[intégration] repas pendant 8 s : %s ; %d observations ; %d violations%n",
                Arrays.toString(diff(after, before)), monitor.samples.get(), monitor.violations.get());

        assertThat(monitor.samples.get()).as("le moniteur a bien observé le système").isGreaterThan(100);
        assertThat(monitor.violations.get()).as("exclusion mutuelle").isZero();
        for (int i = 0; i < N; i++) {
            assertThat(after[i] - before[i]).as("repas du philosophe " + i + " (pas de famine)")
                    .isGreaterThanOrEqualTo(5);
        }
        assertLogicalClocksIncrease();
    }

    @Test
    void unPhilosopheIndisponibleBloqueSesVoisinsPuisLaRetransmissionRetablitLeSysteme() throws Exception {
        for (int i = 0; i < N - 1; i++) {
            start(i);                                                     // le philosophe 4 est absent
        }
        SafetyMonitor monitor = new SafetyMonitor();
        Thread.sleep(4000);
        int[] withoutFour = meals();
        System.out.printf("[intégration] repas sans le philosophe 4 : %s%n", Arrays.toString(withoutFour));
        assertThat(withoutFour[3]).as("le philosophe 3 attend le jeton 4, resté chez le philosophe absent")
                .isZero();

        start(4);                                                         // il arrive : les demandes rediffusées l'atteignent
        int[] base = meals();
        await(() -> {
            int[] now = meals();
            for (int i = 0; i < N; i++) {
                if (now[i] - base[i] < 3) {
                    return false;
                }
            }
            return true;
        }, 30_000);
        monitor.stop();
        int[] after = meals();
        System.out.printf("[intégration] repas après l'arrivée du philosophe 4 : %s%n",
                Arrays.toString(diff(after, base)));

        for (int i = 0; i < N; i++) {
            assertThat(after[i] - base[i]).as("le philosophe " + i + " mange de nouveau").isGreaterThanOrEqualTo(3);
        }
        assertThat(monitor.violations.get()).isZero();
    }

    // ------------------------------------------------------------------
    // Démarrage d'un microservice
    // ------------------------------------------------------------------

    private void start(int i) {
        ApplicationContextInitializer<ConfigurableApplicationContext> fakeKafka = context ->
                ((GenericApplicationContext) context).registerBean("kafkaTemplate", KafkaTemplate.class,
                        this::recordingKafkaTemplate);
        ConfigurableApplicationContext context = new SpringApplicationBuilder(PhilosopherServiceApplication.class)
                .initializers(fakeKafka)
                .run("--server.port=" + ports[i],
                        "--philosopher.index=" + i,
                        "--philosopher.peers=" + peers,
                        "--philosopher.think-min-ms=10",
                        "--philosopher.think-max-ms=40",
                        "--philosopher.eat-min-ms=10",
                        "--philosopher.eat-max-ms=20",
                        "--philosopher.retransmit-ms=200",
                        "--philosopher.retry-ms=100",
                        "--spring.main.banner-mode=off",
                        "--logging.level.root=WARN");
        nodes.set(i, context);
    }

    /** KafkaTemplate factice : enregistre (clé, valeur) de chaque envoi, ne contacte aucun broker. */
    @SuppressWarnings("unchecked")
    private KafkaTemplate<String, String> recordingKafkaTemplate() {
        return Mockito.mock(KafkaTemplate.class, invocation -> {
            Object[] args = invocation.getArguments();
            if (invocation.getMethod().getName().equals("send") && args.length == 3) {
                events.add(new String[] {String.valueOf(args[1]), String.valueOf(args[2])});
                return null;
            }
            return Mockito.RETURNS_DEFAULTS.answer(invocation);
        });
    }

    // ------------------------------------------------------------------
    // Observation
    // ------------------------------------------------------------------

    private boolean eating(int i) {
        ConfigurableApplicationContext context = nodes.get(i);
        if (context == null || !context.isActive()) {
            return false;
        }
        try {
            return "EATING".equals(context.getBean(Philosopher.class).node().snapshot().state());
        } catch (RuntimeException e) {
            return false;                                                 // contexte en cours d'arrêt
        }
    }

    /** Repas commencés par chaque philosophe (événements EATING reçus par le faux Kafka). */
    private int[] meals() {
        int[] meals = new int[N];
        for (String[] e : events) {
            if (e[1].contains("\"EATING\"")) {
                int i = Integer.parseInt(e[0].substring("philosophe-".length()));
                meals[i]++;
            }
        }
        return meals;
    }

    private static int[] diff(int[] a, int[] b) {
        int[] d = new int[a.length];
        for (int i = 0; i < a.length; i++) {
            d[i] = a[i] - b[i];
        }
        return d;
    }

    /** Chaque philosophe horodate ses événements avec une horloge strictement croissante. */
    private void assertLogicalClocksIncrease() {
        Map<String, List<Long>> clocks = new HashMap<>();
        for (String[] e : events) {
            Matcher m = CLOCK.matcher(e[1]);
            assertThat(m.find()).as("horloge logique présente dans " + e[1]).isTrue();
            clocks.computeIfAbsent(e[0], k -> new ArrayList<>()).add(Long.parseLong(m.group(1)));
        }
        clocks.forEach((id, values) -> assertThat(values).as("horloge de " + id).isSorted().doesNotHaveDuplicates());
    }

    private static void await(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
    }

    /** Observe en continu que deux voisins ne mangent jamais en même temps. */
    private final class SafetyMonitor {

        final AtomicLong samples = new AtomicLong();
        final AtomicInteger violations = new AtomicInteger();
        private volatile boolean running = true;
        private final Thread thread;

        SafetyMonitor() {
            thread = Thread.ofPlatform().daemon().name("safety-monitor").start(this::loop);
        }

        private void loop() {
            while (running) {
                for (int i = 0; i < N; i++) {
                    int j = (i + 1) % N;                                  // i et j partagent la fourchette j
                    if (eating(i) && eating(j) && confirmed(i, j)) {
                        violations.incrementAndGet();
                        System.out.printf("[intégration] VIOLATION : philosophes %d et %d mangent ensemble%n", i, j);
                    }
                }
                samples.incrementAndGet();
                LockSupport.parkNanos(200_000);
            }
        }

        private boolean confirmed(int i, int j) {
            long t1 = System.nanoTime();
            boolean a = eating(i);
            boolean b = eating(j);
            boolean c = eating(i);
            long t3 = System.nanoTime();
            return a && b && c && (t3 - t1) < 5_000_000;
        }

        void stop() throws InterruptedException {
            running = false;
            thread.join(2000);
        }
    }
}
