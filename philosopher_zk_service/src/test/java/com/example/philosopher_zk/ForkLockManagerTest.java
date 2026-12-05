package com.example.philosopher_zk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.RetryOneTime;
import org.apache.curator.test.TestingServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests du verrou distribué avec un vrai serveur ZooKeeper embarqué (aucun Docker nécessaire). */
class ForkLockManagerTest {

    private static final String BASE = "/philosophers";

    private TestingServer server;
    private final List<CuratorFramework> clients = new ArrayList<>();
    private ExecutorService other;

    @BeforeEach
    void setUp() throws Exception {
        server = new TestingServer(true);
        other = Executors.newSingleThreadExecutor();
    }

    @AfterEach
    void tearDown() throws Exception {
        other.shutdownNow();
        for (CuratorFramework c : clients) {
            c.close();
        }
        server.close();
    }

    private CuratorFramework newClient() throws InterruptedException {
        CuratorFramework c = CuratorFrameworkFactory.newClient(server.getConnectString(), new RetryOneTime(100));
        c.start();
        assertThat(c.blockUntilConnected(10, TimeUnit.SECONDS)).isTrue();
        clients.add(c);
        return c;
    }

    private ForkLockManager philosopher(CuratorFramework client, int index) {
        return new ForkLockManager(client, BASE, "philosophe-" + index, index, 5);
    }

    @Test
    void lesFourchettesSontPrisesDansLOrdreCroissant() throws Exception {
        ForkLockManager dernier = philosopher(newClient(), 4);     // fourchettes 4 et 0
        assertThat(dernier.forks()).containsExactly(0, 4);
    }

    @Test
    void unPhilosopheSeulMangeEtRendSesFourchettes() throws Exception {
        ForkLockManager p0 = philosopher(newClient(), 0);
        p0.acquire();
        assertThat(p0.snapshot().state()).isEqualTo("EATING");
        assertThat(p0.isLockValid()).isTrue();

        p0.release();
        assertThat(p0.snapshot().state()).isEqualTo("THINKING");
        assertThat(p0.snapshot().meals()).isEqualTo(1);
        assertThat(p0.snapshot().violations()).isZero();
    }

    @Test
    void deuxVoisinsNeMangentPasEnMemeTemps() throws Exception {
        ForkLockManager p0 = philosopher(newClient(), 0);           // fourchettes 0 et 1
        ForkLockManager p1 = philosopher(newClient(), 1);           // fourchettes 1 et 2 : partage la 1

        p0.acquire();
        Future<Long> attente = other.submit(p1::acquire);
        assertThatThrownBy(() -> attente.get(500, TimeUnit.MILLISECONDS))
                .isInstanceOf(TimeoutException.class);               // p1 reste bloqué
        assertThat(p1.snapshot().state()).isEqualTo("HUNGRY");

        p0.release();
        attente.get(5, TimeUnit.SECONDS);                            // p1 obtient enfin les deux
        assertThat(p1.snapshot().state()).isEqualTo("EATING");
        other.submit(p1::release).get(5, TimeUnit.SECONDS);          // même thread que l'acquisition
        assertThat(p1.snapshot().violations()).isZero();
    }

    @Test
    void deuxPhilosophesNonVoisinsMangentEnMemeTemps() throws Exception {
        ForkLockManager p0 = philosopher(newClient(), 0);           // fourchettes 0 et 1
        ForkLockManager p2 = philosopher(newClient(), 2);           // fourchettes 2 et 3

        p0.acquire();
        other.submit(p2::acquire).get(5, TimeUnit.SECONDS);          // ne bloque pas
        assertThat(p0.snapshot().state()).isEqualTo("EATING");
        assertThat(p2.snapshot().state()).isEqualTo("EATING");

        p0.release();
        other.submit(p2::release).get(5, TimeUnit.SECONDS);
    }

    @Test
    void laPanneDUnPhilosopheLibereSesFourchettes() throws Exception {
        CuratorFramework clientP0 = newClient();
        ForkLockManager p0 = philosopher(clientP0, 0);
        ForkLockManager p1 = philosopher(newClient(), 1);

        p0.acquire();
        clientP0.close();                                            // panne : la session de p0 se ferme
        clients.remove(clientP0);

        other.submit(p1::acquire).get(10, TimeUnit.SECONDS);         // ses nœuds éphémères ont disparu
        assertThat(p1.snapshot().state()).isEqualTo("EATING");
        other.submit(p1::release).get(5, TimeUnit.SECONDS);
    }
}
