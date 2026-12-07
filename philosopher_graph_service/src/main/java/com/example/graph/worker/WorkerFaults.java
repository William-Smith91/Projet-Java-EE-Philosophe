package com.example.graph.worker;

import java.util.concurrent.ThreadLocalRandom;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Pannes simulées d'un Worker, réglables au démarrage ou à chaud par HTTP (/worker/faults). */
@Component
public class WorkerFaults {

    public record Settings(long delayMs, double failureRate, boolean down) {
    }

    private volatile long delayMs;
    private volatile double failureRate;
    private volatile boolean down;

    public WorkerFaults(@Value("${worker.delay-ms:0}") long delayMs,
                        @Value("${worker.failure-rate:0}") double failureRate) {
        this.delayMs = delayMs;
        this.failureRate = failureRate;
    }

    public Settings settings() {
        return new Settings(delayMs, failureRate, down);
    }

    public Settings update(Long delayMs, Double failureRate, Boolean down) {
        if (delayMs != null) {
            this.delayMs = Math.max(0, delayMs);
        }
        if (failureRate != null) {
            this.failureRate = Math.min(1, Math.max(0, failureRate));
        }
        if (down != null) {
            this.down = down;
        }
        return settings();
    }

    /** Applique la panne simulée : renvoie le code d'erreur à répondre, ou null pour traiter la tâche. */
    public HttpStatus apply() throws InterruptedException {
        if (down) {
            return HttpStatus.SERVICE_UNAVAILABLE;
        }
        if (failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate) {
            return HttpStatus.INTERNAL_SERVER_ERROR;
        }
        if (delayMs > 0) {
            Thread.sleep(delayMs);
        }
        return null;
    }
}
