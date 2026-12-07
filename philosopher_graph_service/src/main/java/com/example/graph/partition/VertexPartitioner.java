package com.example.graph.partition;

import com.example.graph.model.Adjacency;
import com.example.graph.model.Graph;
import com.example.graph.model.IntList;
import java.util.ArrayList;
import java.util.List;

/**
 * Partitionnement par nœuds : le nœud v appartient à la partition owner(v) = v mod P.
 *
 * Degrés : la tâche de la partition p contient toutes les arêtes dont AU MOINS une extrémité appartient à p.
 * Une arête (u, v) avec owner(u) != owner(v) (arête de coupe) est donc envoyée aux deux partitions,
 * mais chaque Worker ne compte que les extrémités qui lui appartiennent : u est compté une seule fois,
 * dans la partition owner(u), et v une seule fois, dans owner(v). Aucun double comptage.
 */
public final class VertexPartitioner {

    private final int partitions;

    public VertexPartitioner(int partitions) {
        if (partitions < 1) {
            throw new IllegalArgumentException("au moins une partition");
        }
        this.partitions = partitions;
    }

    public static int owner(int node, int partitions) {
        return Math.floorMod(node, partitions);
    }

    public int owner(int node) {
        return owner(node, partitions);
    }

    public int partitions() {
        return partitions;
    }

    public List<DegreeTask> degreeTasks(String jobId, Graph graph) {
        IntList[] from = new IntList[partitions];
        IntList[] to = new IntList[partitions];
        for (int p = 0; p < partitions; p++) {
            from[p] = new IntList();
            to[p] = new IntList();
        }
        for (int i = 0; i < graph.edgeCount(); i++) {
            int u = graph.from()[i];
            int v = graph.to()[i];
            int pu = owner(u);
            int pv = owner(v);
            from[pu].add(u);
            to[pu].add(v);
            if (pv != pu) {                                  // arête de coupe : aussi pour l'autre partition
                from[pv].add(u);
                to[pv].add(v);
            }
        }
        List<DegreeTask> tasks = new ArrayList<>(partitions);
        for (int p = 0; p < partitions; p++) {
            tasks.add(new DegreeTask(jobId, p, partitions, from[p].toArray(), to[p].toArray()));
        }
        return tasks;
    }

    /** Nombre d'arêtes de coupe (envoyées à deux Workers). */
    public long cutEdges(Graph graph) {
        long cut = 0;
        for (int i = 0; i < graph.edgeCount(); i++) {
            if (owner(graph.from()[i]) != owner(graph.to()[i])) {
                cut++;
            }
        }
        return cut;
    }

    public List<ReachPartition> reachPartitions(String jobId, Adjacency adjacency) {
        int n = adjacency.nodeCount();
        List<ReachPartition> result = new ArrayList<>(partitions);
        for (int p = 0; p < partitions; p++) {
            IntList nodes = new IntList();
            IntList offsets = new IntList();
            IntList targets = new IntList();
            offsets.add(0);
            for (int v = p; v < n; v += partitions) {
                nodes.add(v);
                for (int k = adjacency.offsets()[v]; k < adjacency.offsets()[v + 1]; k++) {
                    targets.add(adjacency.targets()[k]);
                }
                offsets.add(targets.size());
            }
            result.add(new ReachPartition(jobId, p, partitions, nodes.toArray(), offsets.toArray(), targets.toArray()));
        }
        return result;
    }

    /** Répartit les nœuds d'une frontière selon leur partition. */
    public IntList[] split(int[] frontier) {
        IntList[] byOwner = new IntList[partitions];
        for (int p = 0; p < partitions; p++) {
            byOwner[p] = new IntList();
        }
        for (int v : frontier) {
            byOwner[owner(v)].add(v);
        }
        return byOwner;
    }
}
