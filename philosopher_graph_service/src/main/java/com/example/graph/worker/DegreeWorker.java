package com.example.graph.worker;

import com.example.graph.partition.DegreeResult;
import com.example.graph.partition.DegreeTask;
import com.example.graph.partition.VertexPartitioner;
import java.util.HashMap;
import java.util.Map;

/** Calcul d'un Worker : degré des nœuds de SA partition, à partir des arêtes reçues. */
public final class DegreeWorker {

    private DegreeWorker() {
    }

    public static DegreeResult compute(DegreeTask task) {
        int p = task.partition();
        int partitions = task.partitionCount();
        Map<Integer, Integer> degrees = new HashMap<>();
        for (int i = 0; i < task.from().length; i++) {
            int u = task.from()[i];
            int v = task.to()[i];
            // Règle anti-double comptage : on ne compte que les extrémités qui appartiennent à la partition.
            if (VertexPartitioner.owner(u, partitions) == p) {
                degrees.merge(u, 1, Integer::sum);
            }
            if (VertexPartitioner.owner(v, partitions) == p) {
                degrees.merge(v, 1, Integer::sum);
            }
        }
        int[] nodes = new int[degrees.size()];
        int[] values = new int[degrees.size()];
        int k = 0;
        for (Map.Entry<Integer, Integer> e : degrees.entrySet()) {
            nodes[k] = e.getKey();
            values[k] = e.getValue();
            k++;
        }
        return new DegreeResult(p, nodes, values);
    }
}
