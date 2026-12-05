package com.example.graph.model;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** Graphe aléatoire reproductible (même graine = même graphe), sans boucle ni arête multiple. */
public final class GraphGenerator {

    private GraphGenerator() {
    }

    public static Graph random(int nodes, int edges, long seed, boolean directed) {
        if (nodes < 2) {
            throw new IllegalArgumentException("il faut au moins 2 nœuds");
        }
        long max = directed ? (long) nodes * (nodes - 1) : (long) nodes * (nodes - 1) / 2;
        if (edges < 0 || edges > max / 2) {
            throw new IllegalArgumentException("nombre d'arêtes invalide pour " + nodes + " nœuds (maximum " + max / 2 + ")");
        }
        Random random = new Random(seed);
        Set<Long> seen = new HashSet<>();
        int[] from = new int[edges];
        int[] to = new int[edges];
        int count = 0;
        while (count < edges) {
            int u = random.nextInt(nodes);
            int v = random.nextInt(nodes);
            if (u == v) {
                continue;
            }
            long key = directed ? (long) u * nodes + v : (long) Math.min(u, v) * nodes + Math.max(u, v);
            if (seen.add(key)) {
                from[count] = u;
                to[count] = v;
                count++;
            }
        }
        return new Graph(nodes, from, to, directed);
    }
}
