package com.example.graph.master;

/** Comptes rendus renvoyés par le Master (sérialisés en JSON). */
public final class Reports {

    private Reports() {
    }

    public record DegreeReport(String jobId, int nodes, int edges, int workers, int partitions, long cutEdges,
                               long distributedMs, long sequentialMs, boolean verified, long degreeSum,
                               int maxDegree, TaskScheduler.Stats scheduler) {
    }

    public record ReachReport(String jobId, int nodes, int edges, int source, int target, boolean reachable,
                              int rounds, int visitedNodes, int workers, int partitions, int partitionLoads,
                              long distributedMs, long sequentialMs, boolean verified, TaskScheduler.Stats scheduler) {
    }

    public record BenchmarkRow(String problem, int workers, int nodes, int edges, int partitions,
                               long distributedMs, long sequentialMs, double speedupVsFirstRow, boolean verified) {
    }
}
