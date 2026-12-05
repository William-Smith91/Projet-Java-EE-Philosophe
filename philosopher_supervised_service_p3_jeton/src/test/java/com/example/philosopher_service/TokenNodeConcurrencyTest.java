package com.example.philosopher_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import org.junit.jupiter.api.Test;

/**
 * Tests de concurrence : 5 philosophes, 25 repas chacun.
 * On vérifie (1) qu'une fourchette n'est jamais utilisée par deux philosophes à la fois,
 * (2) que tout le monde finit ses repas (pas d'interblocage, ici avec un délai de 60 s).
 * Ces tests ne PROUVENT pas l'absence d'interblocage ni de famine : ils ne l'observent pas
 * sur les exécutions jouées.
 */
class TokenNodeConcurrencyTest {

    @Test
    void sansPerteDeMessages() throws Exception {
        run(0.0, 0.0);
    }

    @Test
    void avecPertesEtDoublonsDeMessages() throws Exception {
        run(0.3, 0.3);
    }

    private void run(double lossRate, double duplicateRate) throws Exception {
        int n = 5;
        int meals = 25;
        InMemoryNetwork network = new InMemoryNetwork(n, lossRate, duplicateRate);
        TokenNode[] nodes = new TokenNode[n];
        for (int i = 0; i < n; i++) {
            nodes[i] = new TokenNode(i, i, (i + 1) % n, network, 50);
        }
        network.connect(nodes);

        AtomicIntegerArray inUse = new AtomicIntegerArray(n);
        AtomicIntegerArray eaten = new AtomicIntegerArray(n);
        AtomicInteger violations = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(n);
        List<Future<Void>> futures = new ArrayList<>();

        for (int i = 0; i < n; i++) {
            final int me = i;
            final int a = i;
            final int b = (i + 1) % n;
            Callable<Void> philosopher = () -> {
                for (int m = 0; m < meals; m++) {
                    sleepRandom(3);
                    nodes[me].becomeHungry();
                    nodes[me].awaitForks();
                    if (inUse.incrementAndGet(a) > 1) {
                        violations.incrementAndGet();           // fourchette déjà utilisée
                    }
                    if (inUse.incrementAndGet(b) > 1) {
                        violations.incrementAndGet();
                    }
                    sleepRandom(2);                             // il mange
                    inUse.decrementAndGet(a);
                    inUse.decrementAndGet(b);
                    nodes[me].releaseForks();
                    eaten.incrementAndGet(me);
                }
                return null;
            };
            futures.add(pool.submit(philosopher));
        }

        pool.shutdown();
        boolean finished = pool.awaitTermination(60, TimeUnit.SECONDS);
        pool.shutdownNow();
        network.shutdown();

        assertThat(finished).as("les philosophes n'ont pas fini à temps : blocage ?").isTrue();
        for (Future<Void> future : futures) {
            future.get();                                       // relance une éventuelle exception
        }
        assertThat(violations.get()).as("exclusion mutuelle violée").isZero();
        for (int i = 0; i < n; i++) {
            assertThat(eaten.get(i)).as("repas du philosophe " + i).isEqualTo(meals);
        }
    }

    private static void sleepRandom(long maxMs) throws InterruptedException {
        Thread.sleep(ThreadLocalRandom.current().nextLong(0, maxMs + 1));
    }

    /** Réseau en mémoire : messages asynchrones, désordonnés, parfois perdus ou dupliqués. */
    private static class InMemoryNetwork implements PeerNetwork {

        private final int size;
        private final double lossRate;
        private final double duplicateRate;
        private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
        private volatile TokenNode[] nodes;

        InMemoryNetwork(int size, double lossRate, double duplicateRate) {
            this.size = size;
            this.lossRate = lossRate;
            this.duplicateRate = duplicateRate;
        }

        void connect(TokenNode[] nodes) {
            this.nodes = nodes;
        }

        void shutdown() {
            pool.shutdownNow();
        }

        @Override
        public int size() {
            return size;
        }

        @Override
        public void sendRequest(int to, TokenRequest request) {
            if (lost()) {
                return;                                         // perdue : le nœud la rediffusera
            }
            pool.execute(() -> nodes[to].onRequest(request));
        }

        @Override
        public void sendToken(int to, TokenTransfer transfer) {
            pool.execute(() -> {
                while (lost()) {
                    sleepQuietly(2);                            // perdu : l'émetteur réessaie
                }
                nodes[to].onToken(transfer);
                if (ThreadLocalRandom.current().nextDouble() < duplicateRate) {
                    nodes[to].onToken(transfer);                // doublon
                }
            });
        }

        @Override
        public void sendRelease(int to, ReleaseNotice notice) {
            pool.execute(() -> {
                while (lost()) {
                    sleepQuietly(2);
                }
                nodes[to].onRelease(notice);
            });
        }

        private boolean lost() {
            return ThreadLocalRandom.current().nextDouble() < lossRate;
        }

        private static void sleepQuietly(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}