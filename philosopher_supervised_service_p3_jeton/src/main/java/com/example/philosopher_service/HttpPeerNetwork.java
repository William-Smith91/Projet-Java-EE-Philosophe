package com.example.philosopher_service;

import jakarta.annotation.PreDestroy;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Messages HTTP entre philosophes. Les paramètres passent dans l'URL (pas de corps JSON). */
@Component
public class HttpPeerNetwork implements PeerNetwork {

    private static final Logger log = LoggerFactory.getLogger(HttpPeerNetwork.class);

    private final List<String> urls;
    private final long retryMs;
    private final RestClient rest;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public HttpPeerNetwork(@Value("${philosopher.peers}") String peers,
                           @Value("${philosopher.retry-ms}") long retryMs) {
        this.urls = Arrays.stream(peers.split(",")).map(String::trim).toList();
        this.retryMs = retryMs;
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.rest = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public int size() {
        return urls.size();
    }

    /** Une seule tentative : si elle est perdue, le nœud rediffuse sa demande plus tard. */
    @Override
    public void sendRequest(int to, TokenRequest r) {
        executor.execute(() -> {
            try {
                post(to, "/protocol/request?from={a}&ts={b}&first={c}&second={d}",
                        r.from(), r.ts(), r.firstFork(), r.secondFork());
            } catch (RuntimeException e) {
                log.debug("demande vers {} non livrée ({})", to, e.getMessage());
            }
        });
    }

    /**
     * Un jeton est réessayé jusqu'au succès : on ne le « reprend » jamais, car le destinataire
     * a pu le recevoir alors que la réponse s'est perdue (il y aurait alors deux jetons).
     * Le numéro de transfert permet au destinataire d'ignorer les doublons.
     */
    @Override
    public void sendToken(int to, TokenTransfer t) {
        executor.execute(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    post(to, "/protocol/token?fork={a}&seq={b}&from={c}&clock={d}",
                            t.fork(), t.seq(), t.from(), t.clock());
                    return;
                } catch (RuntimeException e) {
                    log.warn("jeton {} vers {} non livré, nouvel essai ({})", t.fork(), to, e.getMessage());
                    if (!pause()) {
                        return;
                    }
                }
            }
        });
    }

    @Override
    public void sendRelease(int to, ReleaseNotice n) {
        executor.execute(() -> {
            for (int attempt = 0; attempt < 5 && !Thread.currentThread().isInterrupted(); attempt++) {
                try {
                    post(to, "/protocol/release?from={a}&ts={b}&clock={c}", n.from(), n.ts(), n.clock());
                    return;
                } catch (RuntimeException e) {
                    if (!pause()) {
                        return;
                    }
                }
            }
        });
    }

    private void post(int to, String pathAndQuery, Object... variables) {
        rest.post().uri(urls.get(to) + pathAndQuery, variables).retrieve().toBodilessEntity();
    }

    private boolean pause() {
        try {
            Thread.sleep(retryMs);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}