package com.example.graph.partition;

/**
 * Tâche envoyée à un Worker : la partition p et toutes les arêtes qui touchent au moins un nœud de p.
 * Une arête qui relie deux partitions est envoyée aux deux (voir VertexPartitioner).
 */
public record DegreeTask(String jobId, int partition, int partitionCount, int[] from, int[] to) {
}
