package com.example.supervisor_service;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class SupervisorServiceApplication {

    private static final Logger log = LoggerFactory.getLogger(SupervisorServiceApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(SupervisorServiceApplication.class, args);
    }

    @Bean
    public ForkTable forkTable(@Value("${supervisor.fork-count}") int forkCount,
                               @Value("${supervisor.check-to-act-delay-ms}") long delayMs,
                               @Value("${supervisor.locking}") boolean locking) {
        log.info("Superviseur démarré : {} fourchettes, verrou = {}, délai vérification->écriture = {} ms",
                forkCount, locking, delayMs);
        return new ForkTable(forkCount, delayMs, locking);
    }
}