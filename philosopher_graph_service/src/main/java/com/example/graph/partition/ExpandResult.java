package com.example.graph.partition;

/** Successeurs (sans doublon) des nœuds de la frontière confiés au Worker. */
public record ExpandResult(int partition, int[] neighbors) {
}
