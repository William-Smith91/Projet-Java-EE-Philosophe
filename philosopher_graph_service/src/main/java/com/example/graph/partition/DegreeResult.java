package com.example.graph.partition;

/** Résultat partiel : degré de chaque nœud de la partition (nœuds de degré nul omis). */
public record DegreeResult(int partition, int[] nodes, int[] degrees) {
}
