package com.example.supervisor_service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicIntegerArray;
import org.junit.jupiter.api.Test;

class ForkTableLockingTest {

    /** Lance toutes les demandes exactement en même temps et renvoie le nombre de demandes acceptées. */
    private static long grantedAmongSimultaneous(ForkTable table, int[][] pairs) throws Exception {
        int n = pairs.length;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int[] pair = pairs[i];
            String name = "philosophe-" + i;
            Callable<Boolean> request = () -> {
                ready.countDown();
                go.await();                                   // tous partent en même temps
                return table.takeBoth(pair[0], pair[1], name);
            };
            results.add(pool.submit(request));
        }
        ready.await();
        go.countDown();
        long granted = 0;
        for (Future<Boolean> result : results) {
            if (result.get(10, TimeUnit.SECONDS)) {
                granted++;
            }
        }
        pool.shutdown();
        return granted;
    }

    // ---------- 3.1 : sans verrou ----------

    /**
     * Faille (3.1) : platon demande (0,1) et ribery demande (1,2) au même instant.
     * Sans verrou, les deux voient la fourchette 1 libre et les deux l'obtiennent.
     * Ce test est vert parce qu'il vérifie que la faille se produit.
     */
    @Test
    void sansVerrou_faille_deuxVoisinsObtiennentLaFourchettePartagee() throws Exception {
        ForkTable table = new ForkTable(5, 50, false);
        assertThat(grantedAmongSimultaneous(table, new int[][] {{0, 1}, {1, 2}})).isEqualTo(2);
    }

    // ---------- 3.2 : avec verrou ----------

    /** Avec verrou, une seule des deux demandes aboutit, et l'exclusion mutuelle n'est jamais violée. */
    @Test
    void avecVerrou_unSeulVoisinObtientLaFourchettePartagee() throws Exception {
        ForkTable table = new ForkTable(5, 50, true);
        assertThat(grantedAmongSimultaneous(table, new int[][] {{0, 1}, {1, 2}})).isEqualTo(1);
        assertThat(table.conflicts()).isZero();
    }

    @Test
    void avecVerrou_huitDemandesSimultanneesSurLesMemesFourchettes() throws Exception {
        ForkTable table = new ForkTable(5, 10, true);
        int[][] pairs = new int[8][];
        for (int i = 0; i < pairs.length; i++) {
            pairs[i] = new int[] {0, 1};
        }
        assertThat(grantedAmongSimultaneous(table, pairs)).isEqualTo(1);
        assertThat(table.conflicts()).isZero();
    }

    // ---------- comportement commun aux deux modes ----------

    /** Tout ou rien : si une des deux fourchettes est prise, l'autre n'est pas réservée. */
    @Test
    void toutOuRien() {
        for (boolean locking : new boolean[] {false, true}) {
            ForkTable table = new ForkTable(5, 0, locking);
            table.take(1, "x");
            assertThat(table.takeBoth(0, 1, "y")).isFalse();
            assertThat(table.isFree(0)).isTrue();
        }
    }

    /** Seul le propriétaire libère : un renvoi tardif ne libère pas la fourchette d'un autre. */
    @Test
    void seulLeProprietaireLibereSesFourchettes() {
        ForkTable table = new ForkTable(5, 0, true);
        table.takeBoth(0, 1, "platon");
        table.releaseBoth(0, 1, "kant");
        assertThat(table.isFree(0)).isFalse();
        table.releaseBoth(0, 1, "platon");
        assertThat(table.isFree(0)).isTrue();
        assertThat(table.isFree(1)).isTrue();
    }

    /**
     * Avec verrou : 5 philosophes mangent 20 fois chacun. On vérifie que
     *  - jamais deux philosophes ne tiennent la même fourchette (exclusion mutuelle),
     *  - tout le monde finit ses repas dans le délai : pas d'interblocage.
     * Ce test ne prouve pas l'absence de famine (voir le rapport).
     */
    @Test
    void avecVerrou_exclusionMutuelleEtPasDInterblocage() throws Exception {
        int n = 5;
        int meals = 20;
        ForkTable table = new ForkTable(n, 2, true);
        AtomicIntegerArray inUse = new AtomicIntegerArray(n);
        AtomicInteger violations = new AtomicInteger();
        AtomicInteger eaten = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(n);

        for (int i = 0; i < n; i++) {
            final int first = i;
            final int second = (i + 1) % n;
            final String name = "philosophe-" + i;
            pool.submit(() -> {
                for (int m = 0; m < meals; m++) {
                    while (!table.takeBoth(first, second, name)) {
                        Thread.sleep(1);
                    }
                    if (inUse.incrementAndGet(first) > 1) {
                        violations.incrementAndGet();
                    }
                    if (inUse.incrementAndGet(second) > 1) {
                        violations.incrementAndGet();
                    }
                    Thread.sleep(1);                              // il mange
                    inUse.decrementAndGet(first);
                    inUse.decrementAndGet(second);
                    table.releaseBoth(first, second, name);
                    eaten.incrementAndGet();
                }
                return null;
            });
        }
        pool.shutdown();

        assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();   // sinon : interblocage
        assertThat(violations.get()).isZero();
        assertThat(eaten.get()).isEqualTo(n * meals);
    }
}
