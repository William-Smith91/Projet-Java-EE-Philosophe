package com.example.graph.master;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Distribution de tâches aux Workers, tolérante aux pannes et aux retards.
 *
 * 1. Modèle « pull » : un thread par Worker vient chercher la tâche suivante dès qu'il est libre ;
 *    un Worker rapide traite donc plus de tâches qu'un Worker lent (équilibrage naturel).
 * 2. Échec (Worker arrêté, erreur HTTP, délai dépassé) : la tâche est remise en file et un autre Worker la reprend.
 *    Le Worker fautif attend de plus en plus longtemps avant de redemander une tâche.
 * 3. Retard : quand la file est vide, un Worker libre lance une copie d'une tâche en cours depuis trop longtemps
 *    (exécution spéculative, comme les « backup tasks » de MapReduce).
 * 4. Correction : pour chaque tâche, SEUL LE PREMIER RÉSULTAT est retenu. Une copie ou un Worker en retard
 *    qui répond ensuite est ignoré : aucune partition n'est comptée deux fois.
 * 5. Affinité (facultative) : une tâche peut préférer un Worker ; un autre ne la prend que si elle attend
 *    depuis plus de stealAfterMs, ou après un échec.
 */
public final class TaskScheduler {

    private static final Logger log = LoggerFactory.getLogger(TaskScheduler.class);

    @FunctionalInterface
    public interface Call<T, R> {
        R execute(String worker, T task) throws Exception;
    }

    /** Bilan d'une exécution. completedByWorker : résultats retenus par Worker. */
    public record Stats(int tasks, int attempts, int failures, int requeued, int speculative,
                        int lateIgnored, Map<String, Integer> completedByWorker) {

        public static Stats empty() {
            return new Stats(0, 0, 0, 0, 0, 0, Map.of());
        }

        public Stats plus(Stats other) {
            Map<String, Integer> merged = new TreeMap<>(completedByWorker);
            other.completedByWorker.forEach((w, n) -> merged.merge(w, n, Integer::sum));
            return new Stats(tasks + other.tasks, attempts + other.attempts, failures + other.failures,
                    requeued + other.requeued, speculative + other.speculative,
                    lateIgnored + other.lateIgnored, merged);
        }
    }

    public record Outcome<R>(Map<Integer, R> results, Stats stats) {
    }

    public static final class JobFailedException extends RuntimeException {
        public JobFailedException(String message) {
            super(message);
        }
    }

    private final long speculateAfterMs;
    private final long stealAfterMs;
    private final int maxAttemptsPerTask;
    private final long failurePauseMs;
    private final long jobTimeoutMs;

    public TaskScheduler(long speculateAfterMs, long stealAfterMs, int maxAttemptsPerTask,
                         long failurePauseMs, long jobTimeoutMs) {
        this.speculateAfterMs = speculateAfterMs;
        this.stealAfterMs = stealAfterMs;
        this.maxAttemptsPerTask = maxAttemptsPerTask;
        this.failurePauseMs = failurePauseMs;
        this.jobTimeoutMs = jobTimeoutMs;
    }

    /** Sans affinité : n'importe quel Worker peut prendre n'importe quelle tâche. */
    public <T, R> Outcome<R> run(List<T> tasks, ToIntFunction<T> idOf, List<String> workers, Call<T, R> call)
            throws InterruptedException {
        return run(tasks, idOf, t -> null, workers, call);
    }

    public <T, R> Outcome<R> run(List<T> tasks, ToIntFunction<T> idOf, Function<T, String> preferredWorker,
                                 List<String> workers, Call<T, R> call) throws InterruptedException {
        if (workers.isEmpty()) {
            throw new IllegalArgumentException("aucun Worker");
        }
        Job<T, R> job = new Job<>(tasks, idOf, preferredWorker, call);
        if (tasks.isEmpty()) {
            return new Outcome<>(Map.of(), job.stats());
        }
        for (String worker : workers) {
            Thread.ofPlatform().daemon().name("master-" + worker).start(() -> job.workerLoop(worker));
        }
        if (!job.done.await(jobTimeoutMs, TimeUnit.MILLISECONDS)) {
            job.fail("délai global dépassé (" + jobTimeoutMs + " ms)");
        }
        if (job.failure != null) {
            throw new JobFailedException(job.failure);
        }
        // Les Workers encore occupés (copies, retardataires) finissent en arrière-plan ; leurs réponses seront ignorées.
        return new Outcome<>(Map.copyOf(job.results), job.stats());
    }

    /** État d'une exécution. Les champs non concurrents sont protégés par le verrou de l'objet Job. */
    private final class Job<T, R> {

        private final Map<Integer, T> byId = new HashMap<>();
        private final Function<T, String> preferredWorker;
        private final Call<T, R> call;
        private final int total;

        private final Map<Integer, R> results = new ConcurrentHashMap<>();
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile String failure;

        private final Deque<Integer> pending = new ArrayDeque<>();
        private final Map<Integer, Long> queuedAt = new HashMap<>();
        private final Map<Integer, String> preferred = new HashMap<>();
        private final Map<Integer, Long> runningSince = new HashMap<>();
        private final Map<Integer, Integer> inFlight = new HashMap<>();
        private final Map<Integer, Integer> attemptsPerTask = new HashMap<>();

        private final AtomicInteger attempts = new AtomicInteger();
        private final AtomicInteger failures = new AtomicInteger();
        private final AtomicInteger requeued = new AtomicInteger();
        private final AtomicInteger speculative = new AtomicInteger();
        private final AtomicInteger lateIgnored = new AtomicInteger();
        private final Map<String, Integer> completedBy = new ConcurrentHashMap<>();

        Job(List<T> tasks, ToIntFunction<T> idOf, Function<T, String> preferredWorker, Call<T, R> call) {
            this.preferredWorker = preferredWorker;
            this.call = call;
            long now = System.currentTimeMillis();
            for (T task : tasks) {
                int id = idOf.applyAsInt(task);
                byId.put(id, task);
                pending.addLast(id);
                queuedAt.put(id, now);
                String p = preferredWorker.apply(task);
                if (p != null) {
                    preferred.put(id, p);
                }
            }
            this.total = byId.size();
        }

        Stats stats() {
            return new Stats(total, attempts.get(), failures.get(), requeued.get(), speculative.get(),
                    lateIgnored.get(), new TreeMap<>(completedBy));
        }

        void workerLoop(String worker) {
            int consecutiveFailures = 0;
            while (done.getCount() > 0) {
                Integer id = next(worker);
                if (id == null) {
                    sleep(5);
                    continue;
                }
                attempts.incrementAndGet();
                try {
                    R result = call.execute(worker, byId.get(id));
                    consecutiveFailures = 0;
                    if (results.putIfAbsent(id, result) == null) {
                        completedBy.merge(worker, 1, Integer::sum);
                    } else {
                        lateIgnored.incrementAndGet();      // une autre copie a déjà répondu
                    }
                    finished(id);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (Exception e) {
                    failures.incrementAndGet();
                    consecutiveFailures++;
                    log.warn("tâche {} échouée sur {} ({}), relance", id, worker, e.toString());
                    failed(id);
                    sleep(Math.min(failurePauseMs << Math.min(consecutiveFailures - 1, 5), 5000));
                }
            }
        }

        /** Choisit la prochaine tâche pour ce Worker, ou null s'il n'y a rien à faire pour l'instant. */
        synchronized Integer next(String worker) {
            if (done.getCount() == 0) {
                return null;
            }
            long now = System.currentTimeMillis();
            Integer chosen = take(worker, now);
            if (chosen == null) {
                chosen = speculate(now);
            }
            if (chosen == null) {
                return null;
            }
            int count = attemptsPerTask.merge(chosen, 1, Integer::sum);
            if (count > maxAttemptsPerTask) {
                fail("tâche " + chosen + " : " + maxAttemptsPerTask + " essais sans succès");
                return null;
            }
            inFlight.merge(chosen, 1, Integer::sum);
            runningSince.putIfAbsent(chosen, now);
            return chosen;
        }

        /** 1) une tâche réservée à ce Worker ; 2) une tâche sans préférence ; 3) une tâche qui attend trop. */
        private Integer take(String worker, long now) {
            Integer stealable = null;
            Integer free = null;
            for (Iterator<Integer> it = pending.iterator(); it.hasNext(); ) {
                int id = it.next();
                if (results.containsKey(id)) {
                    it.remove();
                    continue;
                }
                String p = preferred.get(id);
                if (worker.equals(p)) {
                    it.remove();
                    return id;
                }
                if (p == null && free == null) {
                    free = id;
                } else if (p != null && stealable == null && now - queuedAt.get(id) >= stealAfterMs) {
                    stealable = id;
                }
            }
            Integer chosen = free != null ? free : stealable;
            if (chosen != null) {
                pending.remove(chosen);
            }
            return chosen;
        }

        /** File vide : copie d'une tâche en cours depuis plus de speculateAfterMs, sans autre copie en cours. */
        private Integer speculate(long now) {
            for (Map.Entry<Integer, Long> e : runningSince.entrySet()) {
                int id = e.getKey();
                if (!results.containsKey(id) && inFlight.getOrDefault(id, 0) == 1
                        && now - e.getValue() >= speculateAfterMs) {
                    speculative.incrementAndGet();
                    log.info("tâche {} en cours depuis {} ms : copie de secours", id, now - e.getValue());
                    return id;
                }
            }
            return null;
        }

        synchronized void finished(int id) {
            inFlight.merge(id, -1, Integer::sum);
            runningSince.remove(id);
            if (results.size() == total) {
                done.countDown();
            }
        }

        synchronized void failed(int id) {
            int remaining = inFlight.merge(id, -1, Integer::sum);
            if (results.containsKey(id) || remaining > 0) {
                return;                                      // déjà fait, ou une autre copie est en cours
            }
            runningSince.remove(id);
            preferred.remove(id);                            // après un échec, n'importe quel Worker peut la reprendre
            queuedAt.put(id, System.currentTimeMillis());
            pending.addFirst(id);
            requeued.incrementAndGet();
        }

        void fail(String reason) {
            failure = reason;
            done.countDown();
        }

        private void sleep(long ms) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
