package com.example.supervisor_service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** API REST du superviseur. */
@RestController
@RequestMapping("/forks")
public class ForkController {

    private final ForkTable table;
    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong granted = new AtomicLong();
    private final AtomicLong refused = new AtomicLong();

    public ForkController(ForkTable table) {
        this.table = table;
    }

    /** État de toutes les fourchettes (pour observer le système). */
    @GetMapping
    public List<ForkStatus> all() {
        return table.snapshot();
    }

    /** Compteurs : requêtes, attributions, refus, et conflits (violations de l'exclusion mutuelle). */
    @GetMapping("/stats")
    public Map<String, Object> stats() {
        return Map.<String, Object>of(
                "locking", table.isLocking(),
                "requests", requests.get(),
                "granted", granted.get(),
                "refused", refused.get(),
                "conflicts", table.conflicts());
    }

    @GetMapping("/{id}")
    public ForkStatus one(@PathVariable("id") int id) {
        requests.incrementAndGet();
        return table.status(checked(id));
    }

    @PostMapping("/{id}/take")
    public boolean take(@PathVariable("id") int id, @RequestParam("philosopher") String philosopher) {
        requests.incrementAndGet();
        boolean ok = table.take(checked(id), philosopher);
        (ok ? granted : refused).incrementAndGet();
        return ok;
    }

    @PostMapping("/{id}/release")
    public void release(@PathVariable("id") int id) {
        requests.incrementAndGet();
        table.release(checked(id));
    }

    /** Les deux fourchettes en une seule demande : attribuées toutes les deux, ou aucune. */
    @PostMapping("/take-both")
    public boolean takeBoth(@RequestParam("first") int first,
                            @RequestParam("second") int second,
                            @RequestParam("philosopher") String philosopher) {
        requests.incrementAndGet();
        if (first == second) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Deux fourchettes différentes attendues");
        }
        boolean ok = table.takeBoth(checked(first), checked(second), philosopher);
        (ok ? granted : refused).incrementAndGet();
        return ok;
    }

    @PostMapping("/release-both")
    public void releaseBoth(@RequestParam("first") int first,
                            @RequestParam("second") int second,
                            @RequestParam("philosopher") String philosopher) {
        requests.incrementAndGet();
        table.releaseBoth(checked(first), checked(second), philosopher);
    }

    private int checked(int id) {
        if (id < 0 || id >= table.size()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Fourchette inconnue");
        }
        return id;
    }
}
