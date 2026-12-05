package com.example.graph.model;

/** Versions séquentielles, exécutées par le Master pour vérifier les résultats distribués. */
public final class SequentialAlgorithms {

    private SequentialAlgorithms() {
    }

    /** Degré de chaque nœud (une boucle u-u compte 2). Pour un graphe orienté : degré entrant + sortant. */
    public static int[] degrees(Graph graph) {
        int[] degrees = new int[graph.nodeCount()];
        for (int i = 0; i < graph.edgeCount(); i++) {
            degrees[graph.from()[i]]++;
            degrees[graph.to()[i]]++;
        }
        return degrees;
    }

    /** Parcours en largeur : existe-t-il un chemin de source vers target ? */
    public static boolean reachable(Adjacency adjacency, int source, int target) {
        if (source == target) {
            return true;
        }
        int n = adjacency.nodeCount();
        boolean[] visited = new boolean[n];
        int[] queue = new int[n];
        int head = 0;
        int tail = 0;
        visited[source] = true;
        queue[tail++] = source;
        while (head < tail) {
            int u = queue[head++];
            for (int k = adjacency.offsets()[u]; k < adjacency.offsets()[u + 1]; k++) {
                int v = adjacency.targets()[k];
                if (v == target) {
                    return true;
                }
                if (!visited[v]) {
                    visited[v] = true;
                    queue[tail++] = v;
                }
            }
        }
        return false;
    }
}
