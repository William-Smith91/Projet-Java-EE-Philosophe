package com.example.philosopher_zk;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Observation : état, fourchettes, connexion ZooKeeper, temps d'attente, violations détectées. */
@RestController
@RequestMapping("/zk")
public class StatusController {

    private final Philosopher philosopher;

    public StatusController(Philosopher philosopher) {
        this.philosopher = philosopher;
    }

    @GetMapping("/status")
    public ForkLockManager.Status status() {
        return philosopher.forks().snapshot();
    }
}
