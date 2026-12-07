package com.example.philosopher_zk;

import java.time.Instant;

/**
 * Événement envoyé sur Kafka (même format qu'en 3.3, le moniteur ne change pas).
 * logicalClock : horloge logique LOCALE à ce philosophe (1, 2, 3, ...).
 * timestamp    : heure réelle, uniquement pour l'affichage.
 */
public record PhilosopherEvent(
        String philosopherId,
        EventType type,
        long logicalClock,
        Instant timestamp) {
}
