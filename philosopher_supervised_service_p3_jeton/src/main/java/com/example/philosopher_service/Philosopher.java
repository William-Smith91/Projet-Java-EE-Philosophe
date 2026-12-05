package com.example.philosopher_service;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Philosophe de la partie 3.3 : plus de superviseur, il se coordonne avec les autres par jetons.
 *
 *   Penser -> Avoir faim -> Manger -> Penser -> ...
 *
 * Le protocole est dans TokenNode. L'horloge de Lamport de TokenNode sert aussi à horodater
 * les événements Kafka : le moniteur n'a rien à changer (les valeurs croissent, avec des sauts).
 */
@Component
public class Philosopher {

    private static final Logger log = LoggerFactory.getLogger(Philosopher.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final TokenNode node;
    private final String id;
    private final String topic;
    private final int thinkMin, thinkMax, eatMin, eatMax;

    private volatile boolean running;
    private Thread lifeThread;

    public Philosopher(KafkaTemplate<String, String> kafka,
                       JsonMapper json,
                       PeerNetwork network,
                       @Value("${philosopher.id:}") String configuredId,
                       @Value("${philosopher.index}") int index,
                       @Value("${philosopher.topic}") String topic,
                       @Value("${philosopher.think-min-ms}") int thinkMin,
                       @Value("${philosopher.think-max-ms}") int thinkMax,
                       @Value("${philosopher.eat-min-ms}") int eatMin,
                       @Value("${philosopher.eat-max-ms}") int eatMax,
                       @Value("${philosopher.retransmit-ms}") long retransmitMs) {
        int count = network.size();
        if (index < 0 || index >= count) {
            throw new IllegalArgumentException("PHILOSOPHER_INDEX doit être entre 0 et " + (count - 1));
        }
        this.kafka = kafka;
        this.json = json;
        this.id = configuredId.isBlank() ? "philosophe-" + index : configuredId;
        this.node = new TokenNode(index, index, (index + 1) % count, network, retransmitMs);
        this.topic = topic;
        this.thinkMin = thinkMin;
        this.thinkMax = thinkMax;
        this.eatMin = eatMin;
        this.eatMax = eatMax;
        log.info("{} : forks {} et {}", id, index, (index + 1) % count);
    }

    public TokenNode node() {
        return node;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        running = true;
        lifeThread = Thread.ofVirtual().name("philosopher-" + id).start(this::live);
        log.info("{} se met à table", id);
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (lifeThread != null) {
            lifeThread.interrupt();
        }
    }

    private void live() {
        try {
            while (running) {
                think();            // 1. Penser
                getHungry();        // 2. Avoir faim : demander puis attendre les deux jetons
                eat();              // 3. Manger
                backToThinking();   // 4. Rendre les fourchettes et reprendre la pensée
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void think() throws InterruptedException {
        sleepBetween(thinkMin, thinkMax);
    }

    private void getHungry() throws InterruptedException {
        long requestClock = node.becomeHungry();         // horodate et diffuse la demande
        emit(EventType.HUNGRY, requestClock);
        node.awaitForks();                               // reste HUNGRY tant qu'il manque un jeton
    }

    private void eat() throws InterruptedException {
        emit(EventType.EATING, node.tick());
        sleepBetween(eatMin, eatMax);
    }

    private void backToThinking() {
        node.releaseForks();
        emit(EventType.DONE, node.tick());
    }

    private void emit(EventType type, long clock) {
        PhilosopherEvent event = new PhilosopherEvent(id, type, clock, Instant.now());
        kafka.send(topic, id, json.writeValueAsString(event));
        log.info("{} -> {} (horloge {})", id, type, clock);
    }

    private static void sleepBetween(int minMs, int maxMs) throws InterruptedException {
        Thread.sleep(Duration.ofMillis(ThreadLocalRandom.current().nextLong(minMs, maxMs + 1)));
    }
}