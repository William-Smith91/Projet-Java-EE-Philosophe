package com.example.philosopher_service;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Appels HTTP du philosophe vers le superviseur. */
@Component
public class SupervisorClient {

    private final RestClient rest;

    public SupervisorClient(@Value("${supervisor.url}") String url) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(3));
        this.rest = RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    /** « Je demande ces deux fourchettes » : true si le superviseur me les attribue toutes les deux. */
    public boolean takeBoth(int first, int second, String philosopherId) {
        Boolean granted = rest.post()
                .uri("/forks/take-both?first={a}&second={b}&philosopher={p}", first, second, philosopherId)
                .retrieve()
                .body(Boolean.class);
        return Boolean.TRUE.equals(granted);
    }

    /** « Je rends mes deux fourchettes ». */
    public void releaseBoth(int first, int second, String philosopherId) {
        rest.post()
                .uri("/forks/release-both?first={a}&second={b}&philosopher={p}", first, second, philosopherId)
                .retrieve()
                .toBodilessEntity();
    }
}
