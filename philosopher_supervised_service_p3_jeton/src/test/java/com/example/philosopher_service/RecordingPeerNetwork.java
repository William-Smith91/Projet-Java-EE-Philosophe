package com.example.philosopher_service;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicIntegerArray;

/**
 * Réseau factice qui enregistre les messages envoyés, sans les livrer.
 * Sûr entre threads : utilisé par les tests de concurrence à la place d'un mock Mockito.
 */
class RecordingPeerNetwork implements PeerNetwork {

    record SentToken(int to, TokenTransfer transfer) {
    }

    private final int size;
    final AtomicIntegerArray requestsTo;
    final List<SentToken> tokens = new CopyOnWriteArrayList<>();
    final List<ReleaseNotice> releases = new CopyOnWriteArrayList<>();

    RecordingPeerNetwork(int size) {
        this.size = size;
        this.requestsTo = new AtomicIntegerArray(size);
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public void sendRequest(int to, TokenRequest request) {
        requestsTo.incrementAndGet(to);
    }

    @Override
    public void sendToken(int to, TokenTransfer transfer) {
        tokens.add(new SentToken(to, transfer));
    }

    @Override
    public void sendRelease(int to, ReleaseNotice notice) {
        releases.add(notice);
    }

    /** Nombre de fois où le jeton de cette fourchette a été envoyé. */
    long tokensSentFor(int fork) {
        return tokens.stream().filter(t -> t.transfer().fork() == fork).count();
    }
}
