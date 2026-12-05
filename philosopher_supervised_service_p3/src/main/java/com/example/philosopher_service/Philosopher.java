package com.example.philosopher_service;

import jakarta.annotation.PreDestroy;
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
 * Philosophe de la partie 3.1 / 3.2 : il demande ses DEUX fourchettes en une seule requête.
 *
 *   Penser -> Avoir faim -> Manger -> Penser -> ...
 *
 * Il ne tient donc jamais une seule fourchette en attendant l'autre : pas d'interblocage.
 * Que le superviseur utilise un verrou ou non est un réglage du superviseur (locking).
 */
@Component
public class Philosopher {

    public enum State { THINKING, HUNGRY, EATING }

    private static final Logger log = LoggerFactory.getLogger(Philosopher.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final SupervisorClient supervisor;
    private final String id;
    private final String topic;
    private final int firstFork, secondFork;
    private final int thinkMin, thinkMax, eatMin, eatMax, pollMs;

    private volatile State state = State.THINKING;
    private long clock = 0;               // horloge logique locale
    private volatile boolean running;
    private Thread lifeThread;

    public Philosopher(KafkaTemplate<String, String> kafka,
                       JsonMapper json,
                       SupervisorClient supervisor,
                       @Value("${philosopher.id:}") String configuredId,
                       @Value("${philosopher.index}") int index,
                       @Value("${philosopher.count}") int count,
                       @Value("${philosopher.topic}") String topic,
                       @Value("${philosopher.think-min-ms}") int thinkMin,
                       @Value("${philosopher.think-max-ms}") int thinkMax,
                       @Value("${philosopher.eat-min-ms}") int eatMin,
                       @Value("${philosopher.eat-max-ms}") int eatMax,
                       @Value("${philosopher.poll-ms}") int pollMs) {
        this.kafka = kafka;
        this.json = json;
        this.supervisor = supervisor;
        this.id = configuredId.isBlank() ? "philosophe-" + index : configuredId;
        this.firstFork = index;
        this.secondFork = (index + 1) % count;
        this.topic = topic;
        this.thinkMin = thinkMin;
        this.thinkMax = thinkMax;
        this.eatMin = eatMin;
        this.eatMax = eatMax;
        this.pollMs = pollMs;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        running = true;
        lifeThread = Thread.ofVirtual().name("philosopher-" + id).start(this::live);
        log.info("{} se met à table (fourchettes {} et {})", id, firstFork, secondFork);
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
                getHungry();        // 2. Avoir faim (obtenir les deux fourchettes)
                eat();              // 3. Manger
                backToThinking();   // 4. Rendre les fourchettes et reprendre la pensée
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void think() throws InterruptedException {
        state = State.THINKING;
        sleepBetween(thinkMin, thinkMax);
    }

    /** Il reste HUNGRY tant que le superviseur ne lui a pas attribué les deux fourchettes. */
    private void getHungry() throws InterruptedException {
        state = State.HUNGRY;
        emit(EventType.HUNGRY);
        while (running) {
            try {
                if (supervisor.takeBoth(firstFork, secondFork, id)) {
                    log.info("{} a obtenu les fourchettes {} et {}", id, firstFork, secondFork);
                    return;
                }
            } catch (RuntimeException e) {
                log.warn("{} : superviseur injoignable ({})", id, e.getMessage());
            }
            Thread.sleep(pollMs);
        }
        throw new InterruptedException("arrêt du philosophe");
    }

    private void eat() throws InterruptedException {
        state = State.EATING;
        emit(EventType.EATING);
        sleepBetween(eatMin, eatMax);
    }

    private void backToThinking() throws InterruptedException {
        while (running) {
            try {
                supervisor.releaseBoth(firstFork, secondFork, id);
                log.info("{} a rendu les fourchettes {} et {}", id, firstFork, secondFork);
                break;
            } catch (RuntimeException e) {
                log.warn("{} : impossible de rendre les fourchettes ({})", id, e.getMessage());
            }
            Thread.sleep(pollMs);
        }
        state = State.THINKING;
        emit(EventType.DONE);
    }

    private void emit(EventType type) {
        clock++;
        PhilosopherEvent event = new PhilosopherEvent(id, type, clock, Instant.now());
        // la clé du message = id du philosophe : ses événements restent dans l'ordre
        kafka.send(topic, id, json.writeValueAsString(event));
        log.info("{} -> {} (horloge {})", id, type, clock);
    }

    private static void sleepBetween(int minMs, int maxMs) throws InterruptedException {
        Thread.sleep(ThreadLocalRandom.current().nextLong(minMs, maxMs + 1));
    }
}