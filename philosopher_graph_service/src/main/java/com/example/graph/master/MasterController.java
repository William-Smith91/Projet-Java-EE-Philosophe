package com.example.graph.master;

import com.example.graph.master.Reports.BenchmarkRow;
import com.example.graph.master.Reports.DegreeReport;
import com.example.graph.master.Reports.ReachReport;
import com.example.graph.model.GraphGenerator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints du Master (philosophe 0). Le graphe est généré à partir d'une graine : deux appels
 * avec les mêmes paramètres travaillent sur le même graphe.
 */
@RestController
@RequestMapping("/master")
public class MasterController {

    private final MasterService master;

    public MasterController(MasterService master) {
        this.master = master;
    }

    /** Exemple : GET /master/degree?nodes=200000&edges=1000000&workers=4 */
    @GetMapping("/degree")
    public DegreeReport degree(@RequestParam(name = "nodes", defaultValue = "100000") int nodes,
                               @RequestParam(name = "edges", defaultValue = "500000") int edges,
                               @RequestParam(name = "seed", defaultValue = "42") long seed,
                               @RequestParam(name = "workers", required = false) Integer workers)
            throws InterruptedException {
        return master.degrees(GraphGenerator.random(nodes, edges, seed, false), master.workers(workers));
    }

    /** Exemple : GET /master/reach?nodes=100000&edges=150000&source=0&target=99999 (graphe orienté) */
    @GetMapping("/reach")
    public ReachReport reach(@RequestParam(name = "nodes", defaultValue = "100000") int nodes,
                             @RequestParam(name = "edges", defaultValue = "200000") int edges,
                             @RequestParam(name = "seed", defaultValue = "42") long seed,
                             @RequestParam(name = "source", defaultValue = "0") int source,
                             @RequestParam(name = "target", required = false) Integer target,
                             @RequestParam(name = "workers", required = false) Integer workers)
            throws InterruptedException {
        int t = target != null ? target : nodes - 1;
        return master.reach(GraphGenerator.random(nodes, edges, seed, true), source, t, master.workers(workers));
    }

    /** Exemple : GET /master/benchmark?problem=degree&nodes=500000&edges=2000000&workers=1,2,3,4&repeat=3 */
    @GetMapping("/benchmark")
    public List<BenchmarkRow> benchmark(@RequestParam(name = "problem", defaultValue = "degree") String problem,
                                        @RequestParam(name = "nodes", defaultValue = "100000") int nodes,
                                        @RequestParam(name = "edges", defaultValue = "500000") int edges,
                                        @RequestParam(name = "seed", defaultValue = "42") long seed,
                                        @RequestParam(name = "workers", defaultValue = "1,2,3,4") List<Integer> workers,
                                        @RequestParam(name = "repeat", defaultValue = "3") int repeat)
            throws InterruptedException {
        return master.benchmark(problem, nodes, edges, seed, workers, repeat);
    }

    @GetMapping("/workers")
    public List<String> workers() {
        return master.workers(null);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(e.getMessage());
    }

    @ExceptionHandler(TaskScheduler.JobFailedException.class)
    public ResponseEntity<String> jobFailed(TaskScheduler.JobFailedException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("calcul abandonné : " + e.getMessage());
    }
}
