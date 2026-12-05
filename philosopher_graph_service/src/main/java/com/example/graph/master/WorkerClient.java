package com.example.graph.master;

import com.example.graph.partition.DegreeResult;
import com.example.graph.partition.DegreeTask;
import com.example.graph.partition.ExpandRequest;
import com.example.graph.partition.ExpandResult;
import com.example.graph.partition.ReachPartition;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Appels HTTP du Master vers les Workers (corps JSON). Toute erreur lève une exception : la tâche sera relancée. */
@Component
public class WorkerClient {

    private final RestClient rest;

    public WorkerClient(@Value("${graph.task-timeout-ms}") long taskTimeoutMs) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofMillis(taskTimeoutMs));
        this.rest = RestClient.builder().requestFactory(factory).build();
    }

    public DegreeResult degree(String worker, DegreeTask task) {
        DegreeResult result = rest.post().uri(worker + "/worker/degree")
                .contentType(MediaType.APPLICATION_JSON).body(task)
                .retrieve().body(DegreeResult.class);
        if (result == null || result.partition() != task.partition()) {
            throw new IllegalStateException("réponse invalide de " + worker);
        }
        return result;
    }

    public void load(String worker, ReachPartition partition) {
        rest.post().uri(worker + "/worker/reach/partition")
                .contentType(MediaType.APPLICATION_JSON).body(partition)
                .retrieve().toBodilessEntity();
    }

    public ExpandResult expand(String worker, ExpandRequest request) {
        ExpandResult result = rest.post().uri(worker + "/worker/reach/expand")
                .contentType(MediaType.APPLICATION_JSON).body(request)
                .retrieve().body(ExpandResult.class);
        if (result == null || result.partition() != request.partition()) {
            throw new IllegalStateException("réponse invalide de " + worker);
        }
        return result;
    }

    /** Libère la mémoire des Workers à la fin d'un parcours (au mieux : une erreur est ignorée). */
    public void forget(String worker, String jobId) {
        try {
            rest.delete().uri(worker + "/worker/reach/{jobId}", jobId).retrieve().toBodilessEntity();
        } catch (RuntimeException ignored) {
            // Worker arrêté : rien à libérer
        }
    }
}
