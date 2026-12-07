package com.example.graph.partition;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.graph.model.Adjacency;
import com.example.graph.model.Graph;
import com.example.graph.model.GraphGenerator;
import com.example.graph.model.SequentialAlgorithms;
import com.example.graph.worker.DegreeWorker;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Partitionnement et calcul des degrés sans le réseau : on rejoue exactement ce que font Master et Workers. */
class VertexPartitionerTest {

    /** Simule le Master qui rassemble les résultats partiels. */
    private static int[] distributedDegrees(Graph graph, int partitions) {
        int[] degrees = new int[graph.nodeCount()];
        for (DegreeTask task : new VertexPartitioner(partitions).degreeTasks("t", graph)) {
            DegreeResult partial = DegreeWorker.compute(task);
            for (int k = 0; k < partial.nodes().length; k++) {
                degrees[partial.nodes()[k]] += partial.degrees()[k];
            }
        }
        return degrees;
    }

    @Test
    void uneAreteDeCoupeEstEnvoyeeAuxDeuxPartitionsMaisCompteeUneFoisParExtremite() {
        // 0 et 2 dans la partition 0 ; 1 dans la partition 1 (2 partitions, v mod 2)
        Graph graph = new Graph(3, new int[] {0, 0}, new int[] {1, 2}, false);
        List<DegreeTask> tasks = new VertexPartitioner(2).degreeTasks("t", graph);

        assertThat(tasks.get(0).from()).hasSize(2);           // 0-1 (coupe) et 0-2 (interne)
        assertThat(tasks.get(1).from()).hasSize(1);           // 0-1 seulement
        assertThat(distributedDegrees(graph, 2)).containsExactly(2, 1, 1);
    }

    @Test
    void uneBoucleCompteDeux() {
        Graph graph = new Graph(2, new int[] {1, 0}, new int[] {1, 1}, false);
        assertThat(distributedDegrees(graph, 2)).containsExactly(SequentialAlgorithms.degrees(graph));
        assertThat(distributedDegrees(graph, 2)).containsExactly(1, 3);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 8, 64})
    void lesDegresDistribuesEgalentLesDegresSequentiels(int partitions) {
        Graph graph = GraphGenerator.random(2_000, 10_000, 7, false);
        int[] degrees = distributedDegrees(graph, partitions);
        assertThat(degrees).containsExactly(SequentialAlgorithms.degrees(graph));
        assertThat(java.util.Arrays.stream(degrees).sum()).isEqualTo(2 * graph.edgeCount());
    }

    @Test
    void leVolumeEnvoyeVautLesAretesPlusLesAretesDeCoupe() {
        Graph graph = GraphGenerator.random(1_000, 5_000, 3, false);
        VertexPartitioner partitioner = new VertexPartitioner(4);
        long sent = partitioner.degreeTasks("t", graph).stream().mapToLong(t -> t.from().length).sum();
        assertThat(sent).isEqualTo(graph.edgeCount() + partitioner.cutEdges(graph));
    }

    @Test
    void chaqueNoeudAppartientAUneSeulePartitionDAccessibilite() {
        Graph graph = GraphGenerator.random(500, 1_500, 5, true);
        Adjacency adjacency = Adjacency.of(graph);
        List<ReachPartition> partitions = new VertexPartitioner(3).reachPartitions("t", adjacency);

        int[] seen = new int[graph.nodeCount()];
        int totalTargets = 0;
        for (ReachPartition p : partitions) {
            for (int v : p.nodes()) {
                seen[v]++;
                assertThat(VertexPartitioner.owner(v, 3)).isEqualTo(p.partition());
            }
            totalTargets += p.targets().length;
        }
        assertThat(seen).containsOnly(1);
        assertThat(totalTargets).isEqualTo(graph.edgeCount());   // chaque arc est stocké une seule fois
    }
}
