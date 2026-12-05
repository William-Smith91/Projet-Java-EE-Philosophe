package com.example.graph.master;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.graph.GraphServiceApplication;
import com.example.graph.master.Reports.BenchmarkRow;
import com.example.graph.master.Reports.DegreeReport;
import com.example.graph.master.Reports.ReachReport;
import com.example.graph.model.Graph;
import com.example.graph.model.GraphGenerator;
import com.example.graph.worker.WorkerFaults;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.web.client.RestClient;

/**
 * Intégration : 1 Master et 3 Workers, chacun dans son propre contexte Spring Boot avec son serveur HTTP.
 * Les pannes sont injectées en réglant le composant WorkerFaults de chaque Worker.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MasterWorkerIntegrationTest {

    private static final int WORKERS = 3;

    private final List<ConfigurableApplicationContext> workers = new ArrayList<>();
    private ConfigurableApplicationContext masterContext;
    private MasterService master;
    private int masterPort;

    @BeforeAll
    void startAll() throws IOException {
        List<Integer> ports = new ArrayList<>();
        for (int i = 0; i < WORKERS; i++) {
            ports.add(freePort());
        }
        for (int i = 0; i < WORKERS; i++) {
            workers.add(start(ports.get(i), "philosophe-" + (i + 1), ""));
        }
        String urls = ports.stream().map(p -> "http://localhost:" + p).collect(Collectors.joining(","));
        masterPort = freePort();
        masterContext = start(masterPort, "philosophe-0", urls);
        master = masterContext.getBean(MasterService.class);
    }

    @AfterAll
    void stopAll() {
        if (masterContext != null) {
            masterContext.close();
        }
        workers.forEach(ConfigurableApplicationContext::close);
    }

    @BeforeEach
    void healAll() {
        for (ConfigurableApplicationContext w : workers) {
            w.getBean(WorkerFaults.class).update(0L, 0.0, false);
        }
    }

    private static ConfigurableApplicationContext start(int port, String id, String workerUrls) {
        List<String> args = new ArrayList<>(List.of(
                "--server.port=" + port,
                "--philosopher.id=" + id,
                "--graph.task-timeout-ms=5000",
                "--graph.speculate-after-ms=500",
                "--graph.steal-after-ms=200",
                "--spring.main.banner-mode=off",
                "--logging.level.root=WARN"));
        if (!workerUrls.isEmpty()) {
            args.add("--graph.workers=" + workerUrls);
        }
        return new SpringApplicationBuilder(GraphServiceApplication.class).run(args.toArray(String[]::new));
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private WorkerFaults faults(int worker) {
        return workers.get(worker).getBean(WorkerFaults.class);
    }

    // ---- Degrés ----

    @Test
    void lesDegresDistribuesSontExacts() throws Exception {
        Graph graph = GraphGenerator.random(20_000, 100_000, 1, false);
        DegreeReport report = master.degrees(graph, master.workers(null));

        assertThat(report.verified()).isTrue();
        assertThat(report.degreeSum()).isEqualTo(200_000);
        assertThat(report.partitions()).isEqualTo(WORKERS * 2);
        assertThat(report.cutEdges()).isPositive();
        assertThat(report.scheduler().completedByWorker()).hasSize(WORKERS);
    }

    @Test
    void unWorkerArreteNEmpechePasUnResultatExact() throws Exception {
        faults(1).update(null, null, true);                       // le Worker 2 répond 503
        DegreeReport report = master.degrees(GraphGenerator.random(20_000, 100_000, 2, false), master.workers(null));

        assertThat(report.verified()).isTrue();
        assertThat(report.scheduler().failures()).isPositive();
        assertThat(report.scheduler().completedByWorker()).hasSize(WORKERS - 1);
    }

    @Test
    void unWorkerLentEstContourneSansDoubleComptage() throws Exception {
        faults(0).update(4000L, null, null);                      // 4 s par tâche
        long start = System.currentTimeMillis();
        DegreeReport report = master.degrees(GraphGenerator.random(20_000, 100_000, 3, false), master.workers(null));
        long elapsed = System.currentTimeMillis() - start;

        assertThat(report.verified()).as("les résultats tardifs ne faussent pas les degrés").isTrue();
        assertThat(report.scheduler().speculative()).isPositive();
        assertThat(elapsed).as("le Master n'attend pas les 4 s du Worker lent").isLessThan(3500);
    }

    @Test
    void desErreursAleatoiresSontRattrapees() throws Exception {
        for (int i = 0; i < WORKERS; i++) {
            faults(i).update(null, 0.3, null);                    // 30 % de tâches en erreur 500
        }
        DegreeReport report = master.degrees(GraphGenerator.random(20_000, 100_000, 4, false), master.workers(null));
        assertThat(report.verified()).isTrue();
    }

    // ---- Accessibilité ----

    @Test
    void lAccessibiliteDistribueeCorrespondAuParcoursSequentiel() throws Exception {
        Graph graph = GraphGenerator.random(5_000, 8_000, 13, true);      // 23 cibles accessibles sur 39 depuis 0
        int reachable = 0;
        for (int target = 1; target < 40; target++) {
            ReachReport report = master.reach(graph, 0, target, master.workers(null));
            assertThat(report.verified()).as("cible " + target).isTrue();
            if (report.reachable()) {
                reachable++;
            }
        }
        System.out.printf("[partie 5] %d cibles accessibles sur 39%n", reachable);
        assertThat(reachable).as("le test couvre les deux cas").isBetween(1, 38);
    }

    @Test
    void lAccessibiliteSurvitAUnWorkerArrete() throws Exception {
        Graph graph = GraphGenerator.random(5_000, 15_000, 12, true);
        faults(2).update(null, null, true);
        ReachReport report = master.reach(graph, 0, 4_999, master.workers(null));

        assertThat(report.verified()).isTrue();
        assertThat(report.scheduler().completedByWorker()).doesNotContainKey(
                "http://localhost:" + workers.get(2).getEnvironment().getProperty("local.server.port"));
    }

    // ---- Par HTTP, comme un client réel ----

    @Test
    void leMasterRepondParHttp() {
        RestClient http = RestClient.create();
        String json = http.get()
                .uri("http://localhost:" + masterPort + "/master/degree?nodes=5000&edges=20000&seed=9")
                .retrieve().body(String.class);
        assertThat(json).contains("\"verified\":true");
    }

    @Test
    void leBenchmarkMesureChaqueNombreDeWorkers() throws Exception {
        List<BenchmarkRow> rows = master.benchmark("degree", 20_000, 100_000, 5, List.of(1, 2, 3), 1);
        assertThat(rows).extracting(BenchmarkRow::workers).containsExactly(1, 2, 3);
        assertThat(rows).allMatch(BenchmarkRow::verified);
        rows.forEach(r -> System.out.printf("[partie 5] %d Workers : %d ms (séquentiel %d ms), accélération %.2f%n",
                r.workers(), r.distributedMs(), r.sequentialMs(), r.speedupVsFirstRow()));
    }
}
