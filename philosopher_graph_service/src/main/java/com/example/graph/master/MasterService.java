package com.example.graph.master;

import com.example.graph.master.Reports.BenchmarkRow;
import com.example.graph.master.Reports.DegreeReport;
import com.example.graph.master.Reports.ReachReport;
import com.example.graph.model.Adjacency;
import com.example.graph.model.Graph;
import com.example.graph.model.GraphGenerator;
import com.example.graph.model.IntList;
import com.example.graph.model.SequentialAlgorithms;
import com.example.graph.partition.DegreeResult;
import com.example.graph.partition.DegreeTask;
import com.example.graph.partition.ExpandRequest;
import com.example.graph.partition.ExpandResult;
import com.example.graph.partition.ReachPartition;
import com.example.graph.partition.VertexPartitioner;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

/** Le philosophe Master : partitionne le graphe, distribue les tâches, rassemble et vérifie les résultats. */
@Service
public class MasterService {

    private static final Logger log = LoggerFactory.getLogger(MasterService.class);

    private final WorkerClient client;
    private final List<String> workers;
    private final int tasksPerWorker;
    private final TaskScheduler scheduler;

    public MasterService(WorkerClient client,
                         @Value("${graph.workers}") String workers,
                         @Value("${graph.tasks-per-worker}") int tasksPerWorker,
                         @Value("${graph.speculate-after-ms}") long speculateAfterMs,
                         @Value("${graph.steal-after-ms}") long stealAfterMs,
                         @Value("${graph.max-attempts}") int maxAttempts) {
        this.client = client;
        this.workers = Arrays.stream(workers.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        this.tasksPerWorker = Math.max(1, tasksPerWorker);
        this.scheduler = new TaskScheduler(speculateAfterMs, stealAfterMs, maxAttempts, 200, 300_000);
    }

    /** Les `limit` premiers Workers configurés (tous si limit est null). */
    public List<String> workers(Integer limit) {
        if (limit == null || limit >= workers.size()) {
            return workers;
        }
        if (limit < 1) {
            throw new IllegalArgumentException("au moins un Worker");
        }
        return workers.subList(0, limit);
    }

    // ------------------------------------------------------------------
    // Degré de chaque nœud
    // ------------------------------------------------------------------

    public DegreeReport degrees(Graph graph, List<String> active) throws InterruptedException {
        String jobId = "deg-" + UUID.randomUUID().toString().substring(0, 8);
        VertexPartitioner partitioner = new VertexPartitioner(active.size() * tasksPerWorker);

        long start = System.nanoTime();
        List<DegreeTask> tasks = partitioner.degreeTasks(jobId, graph);
        TaskScheduler.Outcome<DegreeResult> outcome =
                scheduler.run(tasks, DegreeTask::partition, active, client::degree);
        int[] degrees = new int[graph.nodeCount()];
        for (DegreeResult partial : outcome.results().values()) {
            for (int k = 0; k < partial.nodes().length; k++) {
                // Chaque nœud n'apparaît que dans le résultat de SA partition : pas de somme de doublons.
                degrees[partial.nodes()[k]] += partial.degrees()[k];
            }
        }
        long distributedMs = elapsedMs(start);

        long seqStart = System.nanoTime();
        int[] expected = SequentialAlgorithms.degrees(graph);
        long sequentialMs = elapsedMs(seqStart);

        long sum = Arrays.stream(degrees).asLongStream().sum();
        boolean verified = Arrays.equals(degrees, expected) && sum == 2L * graph.edgeCount();
        int max = Arrays.stream(degrees).max().orElse(0);
        log.info("{} : {} nœuds, {} arêtes, {} Workers, {} ms (séquentiel {} ms), vérifié={}",
                jobId, graph.nodeCount(), graph.edgeCount(), active.size(), distributedMs, sequentialMs, verified);
        return new DegreeReport(jobId, graph.nodeCount(), graph.edgeCount(), active.size(), partitioner.partitions(),
                partitioner.cutEdges(graph), distributedMs, sequentialMs, verified, sum, max, outcome.stats());
    }

    // ------------------------------------------------------------------
    // Accessibilité : parcours en largeur distribué, niveau par niveau
    // ------------------------------------------------------------------

    public ReachReport reach(Graph graph, int source, int target, List<String> active) throws InterruptedException {
        int n = graph.nodeCount();
        if (source < 0 || source >= n || target < 0 || target >= n) {
            throw new IllegalArgumentException("source et cible doivent être entre 0 et " + (n - 1));
        }
        String jobId = "reach-" + UUID.randomUUID().toString().substring(0, 8);
        VertexPartitioner partitioner = new VertexPartitioner(active.size() * tasksPerWorker);

        long start = System.nanoTime();
        Adjacency adjacency = Adjacency.of(graph);
        Map<Integer, ReachPartition> data = new HashMap<>();
        for (ReachPartition partition : partitioner.reachPartitions(jobId, adjacency)) {
            data.put(partition.partition(), partition);
        }
        AtomicInteger loads = new AtomicInteger();

        BitSet visited = new BitSet(n);                      // tenu par le Master uniquement
        visited.set(source);
        int[] frontier = {source};
        int rounds = 0;
        TaskScheduler.Stats total = TaskScheduler.Stats.empty();

        while (frontier.length > 0 && !visited.get(target)) {
            rounds++;
            IntList[] byOwner = partitioner.split(frontier);
            List<ExpandRequest> requests = new ArrayList<>();
            for (int p = 0; p < byOwner.length; p++) {
                if (byOwner[p].size() > 0) {
                    requests.add(new ExpandRequest(jobId, rounds, p, byOwner[p].toArray()));
                }
            }
            // Affinité : la partition p reste de préférence sur le même Worker, qui l'a déjà en mémoire.
            TaskScheduler.Outcome<ExpandResult> outcome = scheduler.run(requests, ExpandRequest::partition,
                    r -> active.get(r.partition() % active.size()), active,
                    (worker, r) -> expandOn(worker, r, data.get(r.partition()), loads));
            IntList next = new IntList();
            for (ExpandResult partial : outcome.results().values()) {
                for (int v : partial.neighbors()) {
                    if (!visited.get(v)) {
                        visited.set(v);
                        next.add(v);
                    }
                }
            }
            frontier = next.toArray();
            total = total.plus(outcome.stats());
        }
        boolean reachable = visited.get(target);
        long distributedMs = elapsedMs(start);
        for (String worker : active) {
            client.forget(worker, jobId);
        }

        long seqStart = System.nanoTime();
        boolean expected = SequentialAlgorithms.reachable(adjacency, source, target);
        long sequentialMs = elapsedMs(seqStart);

        log.info("{} : {} -> {} accessible={} en {} niveaux, {} ms (séquentiel {} ms), vérifié={}",
                jobId, source, target, reachable, rounds, distributedMs, sequentialMs, reachable == expected);
        return new ReachReport(jobId, n, graph.edgeCount(), source, target, reachable, rounds, visited.cardinality(),
                active.size(), partitioner.partitions(), loads.get(), distributedMs, sequentialMs,
                reachable == expected, total);
    }

    /** Demande l'expansion ; si le Worker ne connaît pas la partition (409), la lui envoie puis réessaie. */
    private ExpandResult expandOn(String worker, ExpandRequest request, ReachPartition partition, AtomicInteger loads) {
        try {
            return client.expand(worker, request);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() != 409) {
                throw e;
            }
            client.load(worker, partition);
            loads.incrementAndGet();
            return client.expand(worker, request);
        }
    }

    // ------------------------------------------------------------------
    // Mesures de performance
    // ------------------------------------------------------------------

    public List<BenchmarkRow> benchmark(String problem, int nodes, int edges, long seed, List<Integer> workerCounts,
                                        int repeat) throws InterruptedException {
        boolean reach = "reach".equals(problem);
        Graph graph = GraphGenerator.random(nodes, edges, seed, reach);
        runOnce(reach, graph, workers(1));                   // échauffement (JIT, connexions HTTP)

        List<long[]> raw = new ArrayList<>();                 // {workers, partitions, médiane ms, séquentiel ms, vérifié}
        for (int count : workerCounts) {
            List<String> active = workers(count);
            long[] times = new long[Math.max(1, repeat)];
            long sequential = 0;
            boolean verified = true;
            int partitions = 0;
            for (int r = 0; r < times.length; r++) {
                Object report = runOnce(reach, graph, active);
                if (report instanceof DegreeReport d) {
                    times[r] = d.distributedMs();
                    sequential = d.sequentialMs();
                    verified &= d.verified();
                    partitions = d.partitions();
                } else if (report instanceof ReachReport rr) {
                    times[r] = rr.distributedMs();
                    sequential = rr.sequentialMs();
                    verified &= rr.verified();
                    partitions = rr.partitions();
                }
            }
            Arrays.sort(times);
            raw.add(new long[] {active.size(), partitions, times[times.length / 2], sequential, verified ? 1 : 0});
        }
        List<BenchmarkRow> rows = new ArrayList<>();
        double base = raw.isEmpty() ? 1 : Math.max(1, raw.get(0)[2]);
        for (long[] r : raw) {
            rows.add(new BenchmarkRow(reach ? "reach" : "degree", (int) r[0], nodes, edges, (int) r[1], r[2], r[3],
                    Math.round(base / Math.max(1, r[2]) * 100) / 100.0, r[4] == 1));
        }
        return rows;
    }

    private Object runOnce(boolean reach, Graph graph, List<String> active) throws InterruptedException {
        return reach ? reach(graph, 0, graph.nodeCount() - 1, active) : degrees(graph, active);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
