package com.example.philosopher_zk;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.recipes.locks.InterProcessMultiLock;
import org.apache.curator.framework.state.ConnectionState;
import org.apache.zookeeper.CreateMode;
import org.apache.zookeeper.KeeperException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Accès aux deux fourchettes d'un philosophe par verrou distribué ZooKeeper (partie 3.4).
 * Cette classe ne connaît ni Spring ni Kafka : elle se teste avec un serveur ZooKeeper embarqué.
 *
 * Principe (recette "lock" de ZooKeeper, implémentée par Curator) :
 *  1. chaque fourchette k est un verrou sous /philosophers/locks/fork-k ;
 *  2. pour prendre un verrou, le client crée un nœud EPHEMERAL_SEQUENTIAL ; le plus petit numéro
 *     détient le verrou, les autres surveillent leur prédécesseur (file FIFO, pas d'effet de troupeau) ;
 *  3. un nœud éphémère disparaît quand la session du client expire : un philosophe tombé
 *     libère ses fourchettes automatiquement.
 *
 * Interblocage : les deux verrous sont toujours pris dans l'ordre croissant des numéros de fourchette
 * (ordre global sur les ressources), donc aucune attente circulaire n'est possible.
 *
 * Garde-fou : pendant le repas, le philosophe crée un nœud éphémère /philosophers/in-use/fork-k.
 * Si ce nœud existe déjà, deux philosophes utilisent la même fourchette : la violation est comptée.
 */
public class ForkLockManager {

    private static final Logger log = LoggerFactory.getLogger(ForkLockManager.class);

    public enum State { THINKING, HUNGRY, EATING }

    public record Status(int index, String philosopherId, String state, List<Integer> forks,
                         boolean connected, long meals, long avgWaitMs, long maxWaitMs,
                         long violations, long lostLocks) {
    }

    private final CuratorFramework client;
    private final String philosopherId;
    private final int index;
    private final int lowFork;
    private final int highFork;
    private final String inUseRoot;
    private final InterProcessMultiLock lock;

    private volatile State state = State.THINKING;
    private volatile boolean sessionValid = true;
    private final Set<Integer> markedForks = new HashSet<>();

    private final AtomicLong meals = new AtomicLong();
    private final AtomicLong totalWaitMs = new AtomicLong();
    private final AtomicLong maxWaitMs = new AtomicLong();
    private final AtomicLong violations = new AtomicLong();
    private final AtomicLong lostLocks = new AtomicLong();

    public ForkLockManager(CuratorFramework client, String basePath, String philosopherId, int index, int count) {
        if (count < 2 || index < 0 || index >= count) {
            throw new IllegalArgumentException("index doit être entre 0 et count-1, avec count >= 2");
        }
        this.client = client;
        this.philosopherId = philosopherId;
        this.index = index;
        int a = index;
        int b = (index + 1) % count;
        this.lowFork = Math.min(a, b);                       // ordre croissant : anti-interblocage
        this.highFork = Math.max(a, b);
        this.inUseRoot = basePath + "/in-use";
        this.lock = new InterProcessMultiLock(client, List.of(
                basePath + "/locks/fork-" + lowFork,
                basePath + "/locks/fork-" + highFork));

        // Connexion suspendue ou perdue : ZooKeeper ne garantit plus que le verrou est à nous.
        client.getConnectionStateListenable().addListener((c, newState) -> {
            if (newState == ConnectionState.SUSPENDED || newState == ConnectionState.LOST) {
                if (sessionValid && state == State.EATING) {
                    lostLocks.incrementAndGet();
                }
                sessionValid = false;
                log.warn("{} : connexion ZooKeeper {}", philosopherId, newState);
            }
        });
    }

    /**
     * Bloque jusqu'à obtenir les deux fourchettes. Renvoie le temps d'attente en millisecondes.
     * Doit être appelé et suivi de release() dans le MÊME thread (verrous Curator liés au thread).
     */
    public long acquire() throws Exception {
        state = State.HUNGRY;
        long start = System.nanoTime();
        lock.acquire();                                      // fourchette basse, puis fourchette haute
        long waited = (System.nanoTime() - start) / 1_000_000;
        sessionValid = true;
        markInUse(lowFork);
        markInUse(highFork);
        meals.incrementAndGet();
        totalWaitMs.addAndGet(waited);
        maxWaitMs.accumulateAndGet(waited, Math::max);
        state = State.EATING;
        return waited;
    }

    /** Rend les deux fourchettes. Sans effet si elles ne sont pas détenues. */
    public void release() {
        for (int fork : List.copyOf(markedForks)) {
            try {
                client.delete().forPath(inUsePath(fork));
            } catch (Exception e) {
                log.debug("{} : nœud in-use de la fourchette {} déjà absent", philosopherId, fork);
            }
        }
        markedForks.clear();
        try {
            if (lock.isAcquiredInThisProcess()) {
                lock.release();
            }
        } catch (Exception e) {
            log.warn("{} : libération du verrou impossible ({}) ; la session ZooKeeper le libérera",
                    philosopherId, e.toString());
        }
        state = State.THINKING;
    }

    /** Vrai tant que la session ZooKeeper garantit encore l'exclusivité des fourchettes. */
    public boolean isLockValid() {
        return sessionValid && client.getZookeeperClient().isConnected();
    }

    public Status snapshot() {
        long n = meals.get();
        return new Status(index, philosopherId, state.name(), List.of(lowFork, highFork),
                client.getZookeeperClient().isConnected(), n,
                n == 0 ? 0 : totalWaitMs.get() / n, maxWaitMs.get(), violations.get(), lostLocks.get());
    }

    public List<Integer> forks() {
        return List.of(lowFork, highFork);
    }

    private void markInUse(int fork) throws Exception {
        String path = inUsePath(fork);
        try {
            client.create()
                    .creatingParentContainersIfNeeded()
                    .withMode(CreateMode.EPHEMERAL)
                    .forPath(path, philosopherId.getBytes(StandardCharsets.UTF_8));
            markedForks.add(fork);
        } catch (KeeperException.NodeExistsException e) {
            violations.incrementAndGet();
            String owner = readOwner(path);
            log.error("VIOLATION : {} a obtenu la fourchette {} alors que {} l'utilise", philosopherId, fork, owner);
        }
    }

    private String readOwner(String path) {
        try {
            return new String(client.getData().forPath(path), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "?";
        }
    }

    private String inUsePath(int fork) {
        return inUseRoot + "/fork-" + fork;
    }
}
