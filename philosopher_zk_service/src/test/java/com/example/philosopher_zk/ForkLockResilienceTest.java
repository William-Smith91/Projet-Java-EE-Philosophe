package com.example.philosopher_zk;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.RetryNTimes;
import org.apache.curator.test.TestingServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Partie 4.4 : résilience de la solution ZooKeeper (3.4) face à une coupure du service de coordination.
 */
class ForkLockResilienceTest {

    private TestingServer server;
    private CuratorFramework client;
    private ExecutorService other;

    @BeforeEach
    void setUp() throws Exception {
        server = new TestingServer(true);
        client = CuratorFrameworkFactory.builder()
                .connectString(server.getConnectString())
                .sessionTimeoutMs(20_000)
                .connectionTimeoutMs(5_000)
                .retryPolicy(new RetryNTimes(50, 200))
                .build();
        client.start();
        assertThat(client.blockUntilConnected(10, TimeUnit.SECONDS)).isTrue();
        other = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    void tearDown() throws Exception {
        other.shutdownNow();
        client.close();
        server.close();
    }

    private static void await(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(50);
        }
    }

    @Test
    void uneCoupureDeZooKeeperInvalideLeRepasPuisLePhilosopheRepart() throws Exception {
        ForkLockManager p0 = new ForkLockManager(client, "/philosophers", "philosophe-0", 0, 5);
        p0.acquire();
        assertThat(p0.isLockValid()).isTrue();

        server.stop();                                                    // ZooKeeper tombe pendant le repas
        await(() -> !p0.isLockValid(), 15_000);
        assertThat(p0.isLockValid()).as("le philosophe sait qu'il n'a plus la garantie d'exclusivité").isFalse();
        assertThat(p0.snapshot().lostLocks()).isEqualTo(1);

        server.restart();                                                 // ZooKeeper revient
        assertThat(client.blockUntilConnected(20, TimeUnit.SECONDS)).isTrue();
        p0.release();                                                     // même thread que acquire()

        other.submit(p0::acquire).get(30, TimeUnit.SECONDS);              // il peut de nouveau manger
        assertThat(p0.snapshot().state()).isEqualTo("EATING");
        assertThat(p0.isLockValid()).isTrue();
        other.submit(p0::release).get(10, TimeUnit.SECONDS);
        assertThat(p0.snapshot().violations()).isZero();
    }

    @Test
    void unPhilosopheQuiAttendPendantLaCoupureFinitParManger() throws Exception {
        CuratorFramework client1 = CuratorFrameworkFactory.builder()
                .connectString(server.getConnectString())
                .sessionTimeoutMs(20_000)
                .retryPolicy(new RetryNTimes(50, 200))
                .build();
        client1.start();
        try {
            assertThat(client1.blockUntilConnected(10, TimeUnit.SECONDS)).isTrue();
            ForkLockManager p0 = new ForkLockManager(client, "/philosophers", "philosophe-0", 0, 5);
            ForkLockManager p1 = new ForkLockManager(client1, "/philosophers", "philosophe-1", 1, 5);

            p0.acquire();                                                 // p0 tient la fourchette 1
            var waiting = other.submit(p1::acquire);                      // p1 attend la fourchette 1
            Thread.sleep(300);
            assertThat(p1.snapshot().state()).isEqualTo("HUNGRY");

            server.stop();
            Thread.sleep(1000);
            server.restart();
            assertThat(client.blockUntilConnected(20, TimeUnit.SECONDS)).isTrue();
            p0.release();

            // L'attente de p1 a pu échouer pendant la coupure : comme le fait Philosopher, on réessaie.
            boolean ate = false;
            try {
                waiting.get(30, TimeUnit.SECONDS);
                ate = true;
            } catch (java.util.concurrent.ExecutionException e) {
                other.submit(p1::release).get(10, TimeUnit.SECONDS);
                other.submit(p1::acquire).get(30, TimeUnit.SECONDS);
                ate = true;
            }
            assertThat(ate).isTrue();
            assertThat(p1.snapshot().state()).isEqualTo("EATING");
            other.submit(p1::release).get(10, TimeUnit.SECONDS);
        } finally {
            client1.close();
        }
    }
}
