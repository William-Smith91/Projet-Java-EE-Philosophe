package com.example.philosopher_zk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.RetryOneTime;
import org.apache.curator.test.TestingServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 5 philosophes, chacun avec son propre client ZooKeeper (comme 5 microservices),
 * démarrent ensemble et mangent 20 fois chacun.
 * On vérifie : aucune fourchette utilisée par deux philosophes à la fois (exclusion mutuelle),
 * tous terminent (pas d'interblocage) et chacun mange autant que les autres (pas de famine).
 */
class ForkLockConcurrencyTest {

    private static final int N = 5;
    private static final int MEALS = 20;

    private TestingServer server;
    private final List<CuratorFramework> clients = new ArrayList<>();

    @BeforeEach
    void setUp() throws Exception {
        server = new TestingServer(true);
    }

    @AfterEach
    void tearDown() throws Exception {
        for (CuratorFramework c : clients) {
            c.close();
        }
        server.close();
    }

    @Test
    void aucuneFourchetteNEstPartageeEtToutLeMondeMange() throws Exception {
        AtomicIntegerArray usersPerFork = new AtomicIntegerArray(N);   // utilisateurs simultanés par fourchette
        AtomicInteger conflicts = new AtomicInteger();
        AtomicIntegerArray mealsDone = new AtomicIntegerArray(N);
        ConcurrentLinkedQueue<Throwable> errors = new ConcurrentLinkedQueue<>();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(N);
        List<ForkLockManager> managers = new ArrayList<>();

        for (int i = 0; i < N; i++) {
            CuratorFramework c = CuratorFrameworkFactory.newClient(server.getConnectString(), new RetryOneTime(100));
            c.start();
            assertThat(c.blockUntilConnected(10, TimeUnit.SECONDS)).isTrue();
            clients.add(c);
            managers.add(new ForkLockManager(c, "/philosophers", "philosophe-" + i, i, N));
        }

        for (int i = 0; i < N; i++) {
            final int me = i;
            final ForkLockManager forks = managers.get(i);
            Thread.ofPlatform().name("test-philosophe-" + i).start(() -> {
                try {
                    start.await();                                   // tout le monde a faim en même temps
                    for (int m = 0; m < MEALS; m++) {
                        forks.acquire();
                        for (int f : forks.forks()) {
                            if (usersPerFork.incrementAndGet(f) != 1) {
                                conflicts.incrementAndGet();
                            }
                        }
                        Thread.sleep(2);                             // manger
                        for (int f : forks.forks()) {
                            usersPerFork.decrementAndGet(f);
                        }
                        forks.release();
                        mealsDone.incrementAndGet(me);
                    }
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    finished.countDown();
                }
            });
        }

        start.countDown();
        assertThat(finished.await(120, TimeUnit.SECONDS))
                .as("tous les philosophes ont terminé : pas d'interblocage").isTrue();
        assertThat(errors).isEmpty();
        assertThat(conflicts.get()).as("exclusion mutuelle").isZero();
        for (int i = 0; i < N; i++) {
            assertThat(mealsDone.get(i)).as("repas du philosophe " + i).isEqualTo(MEALS);
            assertThat(managers.get(i).snapshot().violations()).isZero();
        }
    }
}
