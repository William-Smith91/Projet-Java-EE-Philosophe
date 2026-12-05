package com.example.graph.partition;

/** Un niveau du parcours : « donne-moi les successeurs de ces nœuds de ta partition ». */
public record ExpandRequest(String jobId, int round, int partition, int[] frontier) {
}
