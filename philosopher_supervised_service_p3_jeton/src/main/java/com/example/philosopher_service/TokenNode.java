package com.example.philosopher_service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Un philosophe dans le protocole distribué par jetons (partie 3.3).
 * Cette classe ne connaît ni Spring, ni HTTP, ni Kafka : on peut donc la tester seule.
 *
 * Invariants :
 *  - un jeton n'est détenu que par un seul nœud à la fois (exclusion mutuelle) ;
 *  - un nœud ne mange que lorsqu'il détient ses deux jetons ;
 *  - tout l'état est protégé par un seul verrou : les requêtes HTTP concurrentes sont sérialisées.
 */
public class TokenNode {

    public enum State { THINKING, HUNGRY, EATING }

    public record NodeStatus(int index, String state, long clock,
                             List<Integer> heldForks, int pendingRequests) {
    }

    private final int index;
    private final int firstFork;
    private final int secondFork;
    private final PeerNetwork network;
    private final long retransmitMs;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();

    private State state = State.THINKING;
    private long clock = 0;                                   // horloge de Lamport
    private TokenRequest myRequest;                           // non null quand HUNGRY ou EATING
    private final Set<Integer> held = new TreeSet<>();        // jetons détenus
    private final long[] tokenSeq;                            // dernier numéro de transfert connu, par jeton
    private final long[] lastReleased;                        // dernière demande terminée, par philosophe
    private final Map<Integer, TokenRequest> pending = new HashMap<>();   // demandes des autres, mémorisées

    public TokenNode(int index, int firstFork, int secondFork, PeerNetwork network, long retransmitMs) {
        this.index = index;
        this.firstFork = firstFork;
        this.secondFork = secondFork;
        this.network = network;
        this.retransmitMs = retransmitMs;
        this.tokenSeq = new long[network.size()];
        this.lastReleased = new long[network.size()];
        this.held.add(index);                                 // au départ : le jeton de SA fourchette
    }

    // ------------------------------------------------------------------
    // Côté philosophe (thread de vie)
    // ------------------------------------------------------------------

    /** Il a faim : horodate et diffuse sa demande. Renvoie l'horloge de la demande. */
    public long becomeHungry() {
        lock.lock();
        try {
            if (state != State.THINKING) {
                throw new IllegalStateException("déjà affamé ou en train de manger");
            }
            clock++;
            state = State.HUNGRY;
            myRequest = new TokenRequest(index, clock, firstFork, secondFork);
            startEatingIfPossible();
            broadcastRequest(myRequest);
            return myRequest.ts();
        } finally {
            lock.unlock();
        }
    }

    /** Attend d'avoir les deux jetons. Rediffuse la demande tant qu'elle reste sans réponse. */
    public void awaitForks() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            if (state == State.THINKING) {
                throw new IllegalStateException("appeler becomeHungry() d'abord");
            }
            while (state != State.EATING) {
                boolean signalled = changed.await(retransmitMs, TimeUnit.MILLISECONDS);
                if (!signalled && state != State.EATING) {
                    broadcastRequest(myRequest);              // retransmission (demande peut-être perdue)
                }
            }
        } finally {
            lock.unlock();
        }
    }

    /** Fin du repas : annonce la fin de la demande, puis cède les jetons aux demandeurs. */
    public void releaseForks() {
        lock.lock();
        try {
            if (state != State.EATING) {
                throw new IllegalStateException("pas en train de manger");
            }
            long finished = myRequest.ts();
            state = State.THINKING;
            myRequest = null;
            clock++;
            for (int peer = 0; peer < network.size(); peer++) {
                if (peer != index) {
                    network.sendRelease(peer, new ReleaseNotice(index, finished, clock));
                }
            }
            serve();
        } finally {
            lock.unlock();
        }
    }

    /** Horloge pour horodater un événement local (utilisée pour les événements Kafka). */
    public long tick() {
        lock.lock();
        try {
            return ++clock;
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------
    // Messages reçus des autres philosophes
    // ------------------------------------------------------------------

    public void onRequest(TokenRequest request) {
        lock.lock();
        try {
            clock = Math.max(clock, request.ts()) + 1;
            int from = request.from();
            if (from == index || from < 0 || from >= network.size()) {
                return;
            }
            if (request.ts() <= lastReleased[from]) {
                return;                                       // demande déjà terminée (message en retard)
            }
            TokenRequest known = pending.get(from);
            if (known == null || request.ts() > known.ts()) {
                pending.put(from, request);                   // un doublon (même ts) ne change rien
            }
            serve();
        } finally {
            lock.unlock();
        }
    }

    public void onToken(TokenTransfer transfer) {
        lock.lock();
        try {
            clock = Math.max(clock, transfer.clock()) + 1;
            int fork = transfer.fork();
            if (fork < 0 || fork >= network.size()) {
                return;
            }
            if (transfer.seq() <= tokenSeq[fork]) {
                return;                                       // doublon d'un jeton déjà reçu : ignoré
            }
            tokenSeq[fork] = transfer.seq();
            held.add(fork);
            startEatingIfPossible();
            serve();
        } finally {
            lock.unlock();
        }
    }

    public void onRelease(ReleaseNotice notice) {
        lock.lock();
        try {
            clock = Math.max(clock, notice.clock()) + 1;
            int from = notice.from();
            if (from < 0 || from >= network.size()) {
                return;
            }
            lastReleased[from] = Math.max(lastReleased[from], notice.ts());
            TokenRequest known = pending.get(from);
            if (known != null && known.ts() <= notice.ts()) {
                pending.remove(from);
            }
        } finally {
            lock.unlock();
        }
    }

    public NodeStatus snapshot() {
        lock.lock();
        try {
            return new NodeStatus(index, state.name(), clock, new ArrayList<>(held), pending.size());
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------
    // Interne : appelé verrou tenu
    // ------------------------------------------------------------------

    /** Passe à EATING dès que les deux jetons sont détenus (atomique grâce au verrou). */
    private void startEatingIfPossible() {
        if (state == State.HUNGRY && held.contains(firstFork) && held.contains(secondFork)) {
            state = State.EATING;
            changed.signalAll();
        }
    }

    /**
     * Pour chaque jeton détenu, le cède à la demande la plus prioritaire qui le réclame,
     * sauf si on est en train de manger, ou si on est affamé, qu'on en a besoin et qu'on a priorité.
     */
    private void serve() {
        if (state == State.EATING) {
            return;
        }
        for (int fork : new ArrayList<>(held)) {
            TokenRequest best = null;
            for (TokenRequest candidate : pending.values()) {
                if (candidate.needs(fork) && (best == null || candidate.beats(best))) {
                    best = candidate;
                }
            }
            if (best == null) {
                continue;
            }
            if (state == State.HUNGRY && myRequest.needs(fork) && myRequest.beats(best)) {
                continue;                                     // j'ai la priorité : je garde ce jeton
            }
            giveToken(fork, best.from());
        }
    }

    private void giveToken(int fork, int to) {
        held.remove(fork);
        long seq = ++tokenSeq[fork];
        clock++;
        network.sendToken(to, new TokenTransfer(fork, seq, index, clock));
    }

    private void broadcastRequest(TokenRequest request) {
        for (int peer = 0; peer < network.size(); peer++) {
            if (peer != index) {
                network.sendRequest(peer, request);
            }
        }
    }
}
