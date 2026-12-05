package com.example.philosopher_service;

/** « J'ai faim, je veux les fourchettes firstFork et secondFork. » ts = horloge de Lamport de la demande. */
public record TokenRequest(int from, long ts, int firstFork, int secondFork) {

    boolean needs(int fork) {
        return firstFork == fork || secondFork == fork;
    }

    /** Priorité : plus petit (horodatage, identifiant) d'abord. C'est un ordre total. */
    boolean beats(TokenRequest other) {
        return ts < other.ts || (ts == other.ts && from < other.from);
    }
}
