package com.example.graph.partition;

/**
 * Données d'accessibilité d'une partition, envoyées une fois au Worker qui la traite :
 * les nœuds de la partition et leurs successeurs (format CSR local).
 * Les successeurs de nodes[i] sont targets[offsets[i] .. offsets[i+1]-1].
 */
public record ReachPartition(String jobId, int partition, int partitionCount, int[] nodes, int[] offsets, int[] targets) {
}
