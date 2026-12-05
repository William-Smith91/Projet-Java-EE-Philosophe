package com.example.philosopher_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;

/**
 * Partie 4.3 : tests de concurrence sur UN nœud.
 * Dans le microservice, chaque message HTTP est traité par son propre thread : ici, des dizaines de
 * threads appellent le nœud au même instant (barrière de départ commune). Chaque test est répété
 * 20 fois pour multiplier les entrelacements.
 */
class TokenNodeSimultaneousRequestsTest {

    private static final int THREADS = 40;

    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        pool = Executors.newFixedThreadPool(THREADS);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    /** Lance toutes les actions en même temps et attend qu'elles soient finies. */
    private void runSimultaneously(List<Runnable> actions) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (Runnable action : actions) {
            futures.add(pool.submit(() -> {
                go.await();
                action.run();
                return null;
            }));
        }
        go.countDown();
        for (Future<?> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
    }

    @RepeatedTest(20)
    void desDemandesSimultaneesNeDonnentLeJetonQuAUnSeulPhilosophe() throws Exception {
        RecordingPeerNetwork network = new RecordingPeerNetwork(5);
        TokenNode node = new TokenNode(1, 1, 2, network, 1000);           // pense, détient le jeton 1

        List<Runnable> requests = new ArrayList<>();
        int[] requesters = {0, 2, 3, 4};
        for (int t = 0; t < THREADS; t++) {
            final int from = requesters[t % requesters.length];
            final long ts = 10 + t;
            requests.add(() -> node.onRequest(new TokenRequest(from, ts, from, 1)));
        }
        runSimultaneously(requests);

        assertThat(network.tokensSentFor(1)).as("le jeton 1 n'est parti qu'une fois").isEqualTo(1);
        assertThat(node.snapshot().heldForks()).doesNotContain(1);
    }

    @RepeatedTest(20)
    void unPhilosopheAffamePrioritaireGardeSonJetonFaceADesDemandesSimultanees() throws Exception {
        RecordingPeerNetwork network = new RecordingPeerNetwork(5);
        TokenNode node = new TokenNode(1, 1, 2, network, 1000);
        node.becomeHungry();                                              // horloge 1 : plus ancien que tout le monde

        List<Runnable> requests = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            final int from = (t % 2 == 0) ? 0 : 3;
            final long ts = 100 + t;                                      // le plus petit : 100, envoyé par 0
            requests.add(() -> node.onRequest(new TokenRequest(from, ts, from, 1)));
        }
        runSimultaneously(requests);
        assertThat(network.tokens).as("il a priorité : il ne cède rien").isEmpty();

        node.onToken(new TokenTransfer(2, 1, 2, 500));                    // il obtient sa deuxième fourchette
        assertThat(node.snapshot().state()).isEqualTo("EATING");
        node.releaseForks();

        // Le nœud ne garde que la dernière demande de chaque philosophe : 0 -> 138, 3 -> 139.
        // Quel que soit l'ordre d'arrivée, la plus ancienne des deux est celle de 0.
        assertThat(network.tokensSentFor(1)).isEqualTo(1);
        assertThat(network.tokens.get(0).to()).isZero();
    }

    @RepeatedTest(20)
    void desDoublonsSimultanesDUnJetonNeSontComptesQuUneFois() throws Exception {
        RecordingPeerNetwork network = new RecordingPeerNetwork(5);
        TokenNode node = new TokenNode(0, 0, 1, network, 1000);           // fourchettes 0 et 1
        node.becomeHungry();

        TokenTransfer transfer = new TokenTransfer(1, 1, 1, 5);
        List<Runnable> duplicates = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            duplicates.add(() -> node.onToken(transfer));                 // le même transfert livré 40 fois
        }
        runSimultaneously(duplicates);
        assertThat(node.snapshot().state()).isEqualTo("EATING");
        assertThat(node.snapshot().heldForks()).containsExactly(0, 1);

        node.releaseForks();
        node.onRequest(new TokenRequest(1, 100, 1, 2));                   // le jeton 1 repart vers 1
        node.onToken(transfer);                                           // vieux doublon arrivé en retard
        assertThat(network.tokensSentFor(1)).isEqualTo(1);
        assertThat(node.snapshot().heldForks()).doesNotContain(1);
    }

    @RepeatedTest(20)
    void desJetonsEtDesDemandesMelangesNeCreentJamaisDeuxiemeJeton() throws Exception {
        RecordingPeerNetwork network = new RecordingPeerNetwork(5);
        TokenNode node = new TokenNode(2, 2, 3, network, 1000);           // détient le jeton 2
        TokenTransfer token3 = new TokenTransfer(3, 1, 3, 7);

        List<Runnable> actions = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            final long ts = 10 + t;
            if (t % 3 == 0) {
                actions.add(() -> node.onToken(token3));
            } else {
                final int from = (t % 3 == 1) ? 1 : 4;
                actions.add(() -> node.onRequest(new TokenRequest(from, ts, 2, 3)));
            }
        }
        runSimultaneously(actions);

        // Chaque jeton est soit encore détenu, soit parti exactement une fois.
        for (int fork : new int[] {2, 3}) {
            long sent = network.tokensSentFor(fork);
            boolean held = node.snapshot().heldForks().contains(fork);
            assertThat(sent + (held ? 1 : 0)).as("exemplaires du jeton " + fork).isEqualTo(1);
        }
    }
}
