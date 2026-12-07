package com.example.graph.model;

/**
 * Graphe stocké comme liste d'arêtes : l'arête i va de from[i] à to[i].
 * Non orienté pour le calcul des degrés, orienté pour l'accessibilité.
 */
public record Graph(int nodeCount, int[] from, int[] to, boolean directed) {

    public Graph {
        if (from.length != to.length) {
            throw new IllegalArgumentException("from et to doivent avoir la même longueur");
        }
    }

    public int edgeCount() {
        return from.length;
    }
}
