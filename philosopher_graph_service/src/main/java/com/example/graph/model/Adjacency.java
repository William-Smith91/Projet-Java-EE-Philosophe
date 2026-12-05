package com.example.graph.model;

import java.util.Arrays;

/**
 * Listes de successeurs au format CSR : les voisins du nœud v sont targets[offsets[v] .. offsets[v+1]-1].
 * Pour un graphe non orienté, chaque arête apparaît dans les deux sens.
 */
public record Adjacency(int[] offsets, int[] targets) {

    public static Adjacency of(Graph graph) {
        int n = graph.nodeCount();
        int[] count = new int[n];
        for (int i = 0; i < graph.edgeCount(); i++) {
            count[graph.from()[i]]++;
            if (!graph.directed()) {
                count[graph.to()[i]]++;
            }
        }
        int[] offsets = new int[n + 1];
        for (int v = 0; v < n; v++) {
            offsets[v + 1] = offsets[v] + count[v];
        }
        int[] targets = new int[offsets[n]];
        int[] position = Arrays.copyOf(offsets, n);
        for (int i = 0; i < graph.edgeCount(); i++) {
            int u = graph.from()[i];
            int v = graph.to()[i];
            targets[position[u]++] = v;
            if (!graph.directed()) {
                targets[position[v]++] = u;
            }
        }
        return new Adjacency(offsets, targets);
    }

    public int nodeCount() {
        return offsets.length - 1;
    }
}
