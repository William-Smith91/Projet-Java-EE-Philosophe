package com.example.graph.worker;

import com.example.graph.partition.ExpandRequest;
import com.example.graph.partition.ExpandResult;
import com.example.graph.partition.ReachPartition;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * Partie du parcours en largeur exécutée par un Worker.
 * Il garde en mémoire les partitions reçues ; s'il ne connaît pas la partition demandée
 * (premier appel, ou tâche reprise d'un autre Worker), il répond « vide » et le Master la lui envoie.
 */
@Component
public class ReachWorker {

    private record Loaded(Map<Integer, Integer> index, int[] offsets, int[] targets) {
    }

    private final Map<String, Loaded> partitions = new ConcurrentHashMap<>();

    public void load(ReachPartition partition) {
        Map<Integer, Integer> index = new HashMap<>();
        for (int i = 0; i < partition.nodes().length; i++) {
            index.put(partition.nodes()[i], i);
        }
        partitions.put(key(partition.jobId(), partition.partition()),
                new Loaded(index, partition.offsets(), partition.targets()));
    }

    public Optional<ExpandResult> expand(ExpandRequest request) {
        Loaded loaded = partitions.get(key(request.jobId(), request.partition()));
        if (loaded == null) {
            return Optional.empty();
        }
        Set<Integer> neighbors = new HashSet<>();
        for (int node : request.frontier()) {
            Integer position = loaded.index().get(node);
            if (position == null) {
                continue;                                    // nœud hors de la partition : ignoré
            }
            for (int k = loaded.offsets()[position]; k < loaded.offsets()[position + 1]; k++) {
                neighbors.add(loaded.targets()[k]);
            }
        }
        int[] result = neighbors.stream().mapToInt(Integer::intValue).toArray();
        return Optional.of(new ExpandResult(request.partition(), result));
    }

    public void forget(String jobId) {
        partitions.keySet().removeIf(k -> k.startsWith(jobId + "#"));
    }

    public int loadedPartitions() {
        return partitions.size();
    }

    private static String key(String jobId, int partition) {
        return jobId + "#" + partition;
    }
}
