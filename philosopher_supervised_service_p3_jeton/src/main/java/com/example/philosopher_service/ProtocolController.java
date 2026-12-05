package com.example.philosopher_service;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Points d'entrée du protocole : appelés par les AUTRES philosophes. */
@RestController
@RequestMapping("/protocol")
public class ProtocolController {

    private final Philosopher philosopher;

    public ProtocolController(Philosopher philosopher) {
        this.philosopher = philosopher;
    }

    @PostMapping("/request")
    public void request(@RequestParam("from") int from,
                        @RequestParam("ts") long ts,
                        @RequestParam("first") int first,
                        @RequestParam("second") int second) {
        philosopher.node().onRequest(new TokenRequest(from, ts, first, second));
    }

    @PostMapping("/token")
    public void token(@RequestParam("fork") int fork,
                      @RequestParam("seq") long seq,
                      @RequestParam("from") int from,
                      @RequestParam("clock") long clock) {
        philosopher.node().onToken(new TokenTransfer(fork, seq, from, clock));
    }

    @PostMapping("/release")
    public void release(@RequestParam("from") int from,
                        @RequestParam("ts") long ts,
                        @RequestParam("clock") long clock) {
        philosopher.node().onRelease(new ReleaseNotice(from, ts, clock));
    }

    /** Pour observer : état, horloge, jetons détenus, demandes mémorisées. */
    @GetMapping("/status")
    public TokenNode.NodeStatus status() {
        return philosopher.node().snapshot();
    }
}