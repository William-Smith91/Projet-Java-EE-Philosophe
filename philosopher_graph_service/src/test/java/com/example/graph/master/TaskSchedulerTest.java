package com.example.graph.master;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ConnectException;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Ordonnanceur seul, avec des Workers simulés en mémoire (aucun réseau). */
class TaskSchedulerTest {

    private static final List<Integer> TASKS = IntStream.range(0, 20).boxed().toList();
    private static final List<String> WORKERS = List.of("w1", "w2", "w3");

    /** Speculation après 200 ms, vol après 100 ms, 10 essais, pause de 20 ms après échec, 30 s au total. */
    private final TaskScheduler scheduler = new TaskScheduler(200, 100, 10, 20, 30_000);

    @Test
    void sansPanneChaqueTacheEstExecuteeUneFois() throws Exception {
        TaskScheduler.Outcome<Integer> outcome = scheduler.run(TASKS, t -> t, WORKERS, (w, t) -> t * 10);

        assertThat(outcome.results()).hasSize(20);
        outcome.results().forEach((id, r) -> assertThat(r).isEqualTo(id * 10));
        assertThat(outcome.stats().attempts()).isEqualTo(20);
        assertThat(outcome.stats().failures()).isZero();
    }

    @Test
    void lesTachesDUnWorkerEnPanneSontRelanceesAilleurs() throws Exception {
        TaskScheduler.Outcome<Integer> outcome = scheduler.run(TASKS, t -> t, WORKERS, (w, t) -> {
            if (w.equals("w2")) {
                throw new ConnectException("w2 arrêté");
            }
            Thread.sleep(5);
            return t * 10;
        });

        assertThat(outcome.results()).hasSize(20);
        outcome.results().forEach((id, r) -> assertThat(r).isEqualTo(id * 10));
        assertThat(outcome.stats().failures()).isPositive();
        assertThat(outcome.stats().requeued()).isEqualTo(outcome.stats().failures());
        assertThat(outcome.stats().completedByWorker()).doesNotContainKey("w2");
    }

    @Test
    void unWorkerLentEstDoubleEtSonResultatTardifIgnore() throws Exception {
        AtomicInteger slowCalls = new AtomicInteger();
        long start = System.currentTimeMillis();
        TaskScheduler.Outcome<Integer> outcome = scheduler.run(List.of(0, 1, 2), t -> t, WORKERS, (w, t) -> {
            if (slowCalls.getAndIncrement() == 0) {
                Thread.sleep(3000);                                    // le premier appel répondra bien après les autres
            }
            return t * 10;
        });
        long elapsed = System.currentTimeMillis() - start;

        assertThat(outcome.results()).containsEntry(0, 0).containsEntry(1, 10).containsEntry(2, 20);
        assertThat(outcome.stats().speculative()).as("copie de secours lancée").isPositive();
        assertThat(elapsed).as("le Master n'attend pas le Worker lent").isLessThan(2500);
    }

    @Test
    void unResultatEnDoubleNEstRetenuQuUneFois() throws Exception {
        ConcurrentHashMap<Integer, AtomicInteger> executions = new ConcurrentHashMap<>();
        TaskScheduler fast = new TaskScheduler(10, 100, 10, 20, 30_000);   // spéculation très tôt
        TaskScheduler.Outcome<Integer> outcome = fast.run(List.of(0, 1, 2, 3), t -> t, WORKERS, (w, t) -> {
            executions.computeIfAbsent(t, k -> new AtomicInteger()).incrementAndGet();
            Thread.sleep(100);
            return 1;                                                  // chaque tâche « compte » 1
        });

        int sum = outcome.results().values().stream().mapToInt(Integer::intValue).sum();
        assertThat(sum).as("pas de double comptage malgré les copies").isEqualTo(4);
        assertThat(outcome.stats().speculative()).isPositive();
    }

    @Test
    void siTousLesWorkersSontEnPanneLeCalculEstAbandonne() {
        assertThatThrownBy(() -> scheduler.run(TASKS, t -> t, WORKERS, (w, t) -> {
            throw new ConnectException("arrêté");
        })).isInstanceOf(TaskScheduler.JobFailedException.class);
    }

    @Test
    void lAffiniteEnvoieChaqueTacheAuWorkerPrefere() throws Exception {
        TaskScheduler.Outcome<String> outcome = scheduler.run(TASKS, t -> t, t -> WORKERS.get(t % 3), WORKERS,
                (w, t) -> {
                    Thread.sleep(5);
                    return w;
                });

        outcome.results().forEach((id, w) -> assertThat(w).isEqualTo(WORKERS.get(id % 3)));
    }

    @Test
    void uneTacheReserveeAUnWorkerEnPanneEstReprise() throws Exception {
        TaskScheduler.Outcome<String> outcome = scheduler.run(TASKS, t -> t, t -> WORKERS.get(t % 3), WORKERS,
                (w, t) -> {
                    if (w.equals("w3")) {
                        throw new ConnectException("w3 arrêté");
                    }
                    return w;
                });

        assertThat(outcome.results()).hasSize(20);
        assertThat(outcome.results().values()).doesNotContain("w3");
    }
}
