package com.example.supervisor_service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Les fourchettes, avec ou sans verrou selon le réglage "locking".
 *
 * Section critique : « vérifier que les deux fourchettes sont libres, puis les réserver ».
 *  - locking = false (3.1) : cette séquence n'est pas atomique. Deux threads peuvent tous deux
 *    voir les fourchettes libres, puis les réserver tous les deux (course critique).
 *  - locking = true  (3.2) : la séquence est entourée d'un verrou, donc exécutée d'un bloc.
 *
 * Les deux fourchettes sont demandées ensemble : un philosophe n'en tient donc jamais une seule
 * en attendant l'autre, ce qui supprime la condition « possession et attente » de l'interblocage.
 *
 * conflicts : nombre de fois où une fourchette était DÉJÀ occupée au moment de l'écrire,
 * c'est-à-dire où l'exclusion mutuelle a été violée. Vaut toujours 0 avec le verrou.
 */
public class ForkTable {

    private final String[] owners;            // owners[i] == null : la fourchette i est libre
    private final long checkToActDelayMs;     // simule une vérification lente
    private final boolean locking;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicLong conflicts = new AtomicLong();

    public ForkTable(int forkCount, long checkToActDelayMs, boolean locking) {
        this.owners = new String[forkCount];
        this.checkToActDelayMs = checkToActDelayMs;
        this.locking = locking;
    }

    /** Version de la partie 2 : sans verrou. */
    public ForkTable(int forkCount, long checkToActDelayMs) {
        this(forkCount, checkToActDelayMs, false);
    }

    public int size() {
        return owners.length;
    }

    public boolean isLocking() {
        return locking;
    }

    public long conflicts() {
        return conflicts.get();
    }

    public boolean isFree(int forkId) {
        lock();
        try {
            return owners[forkId] == null;
        } finally {
            unlock();
        }
    }

    /** Une seule fourchette (protocole de la partie 2). */
    public boolean take(int forkId, String philosopherId) {
        lock();
        try {
            if (owners[forkId] != null) {
                return false;
            }
            pause();
            if (owners[forkId] != null) {
                conflicts.incrementAndGet();
            }
            owners[forkId] = philosopherId;
            return true;
        } finally {
            unlock();
        }
    }

    /** Les deux fourchettes ensemble, ou aucune. */
    public boolean takeBoth(int first, int second, String philosopherId) {
        lock();
        try {
            if (owners[first] != null || owners[second] != null) {
                return false;                       // refus : on ne réserve rien
            }
            pause();                                // fenêtre où, sans verrou, un autre thread peut passer
            if (owners[first] != null || owners[second] != null) {
                conflicts.incrementAndGet();        // quelqu'un s'est glissé entre la vérification et l'écriture
            }
            owners[first] = philosopherId;
            owners[second] = philosopherId;
            return true;
        } finally {
            unlock();
        }
    }

    /** Partie 2 : libération acceptée de n'importe qui. */
    public void release(int forkId) {
        lock();
        try {
            owners[forkId] = null;
        } finally {
            unlock();
        }
    }

    /**
     * Libère les deux fourchettes, mais seulement celles que ce philosophe détient.
     * Ainsi un renvoi de la requête (après un délai dépassé) ne libère pas par erreur
     * une fourchette qu'un autre philosophe vient d'obtenir.
     */
    public void releaseBoth(int first, int second, String philosopherId) {
        lock();
        try {
            if (philosopherId.equals(owners[first])) {
                owners[first] = null;
            }
            if (philosopherId.equals(owners[second])) {
                owners[second] = null;
            }
        } finally {
            unlock();
        }
    }

    public ForkStatus status(int forkId) {
        lock();
        try {
            String owner = owners[forkId];
            return new ForkStatus(forkId, owner == null, owner);
        } finally {
            unlock();
        }
    }

    public List<ForkStatus> snapshot() {
        lock();
        try {
            List<ForkStatus> result = new ArrayList<>();
            for (int i = 0; i < owners.length; i++) {
                result.add(status(i));
            }
            return result;
        } finally {
            unlock();
        }
    }

    private void lock() {
        if (locking) {
            lock.lock();
        }
    }

    private void unlock() {
        if (locking) {
            lock.unlock();
        }
    }

    private void pause() {
        if (checkToActDelayMs > 0) {
            try {
                Thread.sleep(checkToActDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}