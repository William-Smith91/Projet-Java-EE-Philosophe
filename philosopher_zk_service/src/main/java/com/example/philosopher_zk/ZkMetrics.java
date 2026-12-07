package com.example.philosopher_zk;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.stereotype.Component;

/**
 * Partie 6 : métriques métier exposées sur /actuator/prometheus.
 * Prometheus les lit toutes les 15 s ; les règles d'alerte s'appuient dessus (famine, violation, déconnexion).
 */
@Component
public class ZkMetrics implements MeterBinder {

    private final Philosopher philosopher;

    public ZkMetrics(Philosopher philosopher) {
        this.philosopher = philosopher;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        String id = philosopher.forks().snapshot().philosopherId();
        FunctionCounter.builder("philosopher.meals", philosopher, p -> p.forks().snapshot().meals())
                .description("Repas pris depuis le démarrage").tag("philosopher", id).register(registry);
        FunctionCounter.builder("philosopher.violations", philosopher, p -> p.forks().snapshot().violations())
                .description("Fourchettes obtenues alors qu'un autre philosophe les utilisait")
                .tag("philosopher", id).register(registry);
        FunctionCounter.builder("philosopher.lost.locks", philosopher, p -> p.forks().snapshot().lostLocks())
                .description("Repas interrompus par une perte de session ZooKeeper")
                .tag("philosopher", id).register(registry);
        Gauge.builder("philosopher.wait.avg.ms", philosopher, p -> p.forks().snapshot().avgWaitMs())
                .description("Attente moyenne avant de manger (ms)").tag("philosopher", id).register(registry);
        Gauge.builder("philosopher.wait.max.ms", philosopher, p -> p.forks().snapshot().maxWaitMs())
                .description("Attente maximale avant de manger (ms)").tag("philosopher", id).register(registry);
        Gauge.builder("philosopher.eating", philosopher,
                        p -> "EATING".equals(p.forks().snapshot().state()) ? 1 : 0)
                .description("1 si le philosophe mange").tag("philosopher", id).register(registry);
        Gauge.builder("philosopher.zookeeper.connected", philosopher,
                        p -> p.forks().snapshot().connected() ? 1 : 0)
                .description("1 si la connexion à ZooKeeper est active").tag("philosopher", id).register(registry);
    }
}
