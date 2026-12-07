package com.example.philosopher_zk;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.curator.framework.CuratorFramework;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Philosophe de la partie 3.4 : même cycle et mêmes événements Kafka que la 3.3,
 * mais l'accès aux fourchettes passe par un verrou distribué ZooKeeper (ForkLockManager)
 * au lieu du protocole par jetons.
 *
 *   Penser -> Avoir faim -> Manger -> Penser -> ...
 */
@Component
public class Philosopher {

    private static final Logger log = LoggerFactory.getLogger(Philosopher.class);

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final ForkLockManager forks;
    private final String id;
    private final String topic;
    private final int thinkMin, thinkMax, eatMin, eatMax;
    private final AtomicLong clock = new AtomicLong();     // horloge logique locale au philosophe

    private volatile boolean running;
    private Thread lifeThread;

    public Philosopher(KafkaTemplate<String, String> kafka,
                       JsonMapper json,
                       CuratorFramework curator,
                       @Value("${philosopher.id:}") String configuredId,
                       @Value("${philosopher.index}") int index,
                       @Value("${philosopher.count}") int count,
                       @Value("${philosopher.topic}") String topic,
                       @Value("${philosopher.think-min-ms}") int thinkMin,
                       @Value("${philosopher.think-max-ms}") int thinkMax,
                       @Value("${philosopher.eat-min-ms}") int eatMin,
                       @Value("${philosopher.eat-max-ms}") int eatMax,
                       @Value("${zookeeper.base-path}") String basePath) {
        this.kafka = kafka;
        this.json = json;
        this.id = configuredId.isBlank() ? "philosophe-" + index : configuredId;
        this.forks = new ForkLockManager(curator, basePath, id, index, count);
        this.topic = topic;
        this.thinkMin = thinkMin;
        this.thinkMax = thinkMax;
        this.eatMin = eatMin;
        this.eatMax = eatMax;
        log.info("{} : forks {} (verrous ZooKeeper pris dans l'ordre croissant)", id, forks.forks());
    }

    public ForkLockManager forks() {
        return forks;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        running = true;
        // Thread classique : les verrous Curator appartiennent au thread qui les prend.
        lifeThread = Thread.ofPlatform().name("philosopher-" + id).start(this::live);
        log.info("{} se met à table", id);
    }

    @PreDestroy
    public void stop() {
        running = false;
        if (lifeThread != null) {
            lifeThread.interrupt();
            try {
                lifeThread.join(2000);                     // laisse le temps de rendre les fourchettes
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void live() {
        while (running) {
            try {
                think();            // 1. Penser
                getHungry();        // 2. Avoir faim : attendre les deux verrous
                eat();              // 3. Manger
                backToThinking();   // 4. Rendre les fourchettes et reprendre la pensée
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (!running) {
                    break;
                }
                log.warn("{} : erreur ZooKeeper ({}), nouvel essai dans 1 s", id, e.toString());
                forks.release();
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        forks.release();
    }

    private void think() throws InterruptedException {
        sleepBetween(thinkMin, thinkMax);
    }

    private void getHungry() throws Exception {
        emit(EventType.HUNGRY);
        long waited = forks.acquire();
        log.debug("{} : fourchettes obtenues après {} ms", id, waited);
    }

    private void eat() throws InterruptedException {
        emit(EventType.EATING);
        long end = System.currentTimeMillis() + ThreadLocalRandom.current().nextLong(eatMin, eatMax + 1);
        while (System.currentTimeMillis() < end) {
            if (!forks.isLockValid()) {
                log.warn("{} : session ZooKeeper perdue pendant le repas, repas interrompu", id);
                return;
            }
            Thread.sleep(Math.min(100, Math.max(1, end - System.currentTimeMillis())));
        }
    }

    private void backToThinking() {
        forks.release();
        emit(EventType.DONE);
    }

    private void emit(EventType type) {
        long c = clock.incrementAndGet();
        PhilosopherEvent event = new PhilosopherEvent(id, type, c, Instant.now());
        kafka.send(topic, id, json.writeValueAsString(event));
        log.info("{} -> {} (horloge {})", id, type, c);
    }

    private static void sleepBetween(int minMs, int maxMs) throws InterruptedException {
        Thread.sleep(Duration.ofMillis(ThreadLocalRandom.current().nextLong(minMs, maxMs + 1)));
    }
}
