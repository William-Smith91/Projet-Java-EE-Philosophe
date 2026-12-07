package com.example.philosopher_service;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Partie 4.4 : résilience de la couche HTTP entre philosophes (HttpPeerNetwork).
 * Un petit serveur HTTP du JDK joue le rôle du pair distant : on peut le démarrer en retard,
 * le ralentir ou lui faire renvoyer des erreurs.
 */
class HttpPeerNetworkResilienceTest {

    private static final long RETRY_MS = 50;

    private HttpServer server;
    private ExecutorService serverThreads;
    private HttpPeerNetwork network;
    private final AtomicInteger received = new AtomicInteger();
    private final AtomicReference<String> lastUri = new AtomicReference<>();

    @AfterEach
    void tearDown() {
        if (network != null) {
            network.shutdown();
        }
        if (server != null) {
            server.stop(0);
        }
        if (serverThreads != null) {
            serverThreads.shutdownNow();
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private void startServer(int port, HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", port), 0);
        server.createContext("/protocol", handler);
        serverThreads = Executors.newCachedThreadPool();
        server.setExecutor(serverThreads);
        server.start();
    }

    /** Pair qui compte les messages reçus et répond avec ce code HTTP. */
    private HttpHandler answering(int status) {
        return exchange -> {
            received.incrementAndGet();
            lastUri.set(exchange.getRequestURI().toString());
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        };
    }

    /** Le pair visé est le philosophe 1 ; l'adresse du philosophe 0 n'est jamais utilisée. */
    private HttpPeerNetwork networkTo(int port) {
        return new HttpPeerNetwork("http://localhost:1,http://localhost:" + port, RETRY_MS);
    }

    private static void await(BooleanSupplier condition, long timeoutMs) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMs;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
    }

    @Test
    void uneDemandeVersUnPairIndisponibleNeBloquePasEtEstPerdue() throws Exception {
        int port = freePort();                                            // aucun serveur : connexion refusée
        network = networkTo(port);

        long start = System.nanoTime();
        network.sendRequest(1, new TokenRequest(0, 1, 0, 1));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertThat(elapsedMs).as("l'envoi est asynchrone").isLessThan(200);

        Thread.sleep(500);
        startServer(port, answering(200));
        Thread.sleep(500);
        assertThat(received.get()).as("une demande perdue n'est pas renvoyée par le réseau "
                + "(c'est TokenNode qui la rediffuse)").isZero();
    }

    @Test
    void uneDemandeRefuseeNEstPasReessayee() throws Exception {
        int port = freePort();
        startServer(port, answering(500));
        network = networkTo(port);

        network.sendRequest(1, new TokenRequest(0, 1, 0, 1));
        Thread.sleep(600);
        assertThat(received.get()).isEqualTo(1);
    }

    @Test
    void unJetonVersUnPairIndisponibleEstReessayeJusquALaLivraison() throws Exception {
        int port = freePort();
        network = networkTo(port);

        network.sendToken(1, new TokenTransfer(1, 7, 0, 42));
        Thread.sleep(1000);                                               // le pair est en panne pendant 1 s
        startServer(port, answering(200));

        await(() -> received.get() >= 1, 10_000);
        Thread.sleep(300);
        assertThat(received.get()).as("livré exactement une fois une fois le pair revenu").isEqualTo(1);
        assertThat(lastUri.get()).contains("/protocol/token").contains("fork=1").contains("seq=7")
                .contains("from=0").contains("clock=42");
    }

    @Test
    void unPairLentProvoqueUnDoublonDeJeton() throws Exception {
        int port = freePort();
        startServer(port, exchange -> {
            int n = received.incrementAndGet();
            if (n == 1) {
                try {
                    Thread.sleep(2500);                                   // plus long que le délai de lecture (2 s)
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        network = networkTo(port);

        network.sendToken(1, new TokenTransfer(1, 1, 0, 1));
        await(() -> received.get() >= 2, 10_000);
        // Le pair a reçu le jeton deux fois : seul le numéro de transfert (seq) permet de
        // l'ignorer (voir TokenNodeTest et TokenNodeSimultaneousRequestsTest).
        assertThat(received.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void unAvisDeFinEstAbandonneApresCinqEssais() throws Exception {
        int port = freePort();
        startServer(port, answering(500));
        network = networkTo(port);

        network.sendRelease(1, new ReleaseNotice(0, 1, 2));
        Thread.sleep(1500);
        assertThat(received.get()).isEqualTo(5);
    }
}
