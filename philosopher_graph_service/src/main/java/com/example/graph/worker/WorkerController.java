package com.example.graph.worker;

import com.example.graph.partition.DegreeResult;
import com.example.graph.partition.DegreeTask;
import com.example.graph.partition.ExpandRequest;
import com.example.graph.partition.ExpandResult;
import com.example.graph.partition.ReachPartition;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Endpoints Worker : appelés par le Master. */
@RestController
@RequestMapping("/worker")
public class WorkerController {

    private final ReachWorker reach;
    private final WorkerFaults faults;

    public WorkerController(ReachWorker reach, WorkerFaults faults) {
        this.reach = reach;
        this.faults = faults;
    }

    @PostMapping("/degree")
    public ResponseEntity<DegreeResult> degree(@RequestBody DegreeTask task) throws InterruptedException {
        HttpStatus fault = faults.apply();
        if (fault != null) {
            return ResponseEntity.status(fault).build();
        }
        return ResponseEntity.ok(DegreeWorker.compute(task));
    }

    @PostMapping("/reach/partition")
    public ResponseEntity<Void> loadPartition(@RequestBody ReachPartition partition) throws InterruptedException {
        HttpStatus fault = faults.apply();
        if (fault != null) {
            return ResponseEntity.status(fault).build();
        }
        reach.load(partition);
        return ResponseEntity.ok().build();
    }

    /** 409 Conflict : partition inconnue de ce Worker, le Master doit d'abord la lui envoyer. */
    @PostMapping("/reach/expand")
    public ResponseEntity<ExpandResult> expand(@RequestBody ExpandRequest request) throws InterruptedException {
        HttpStatus fault = faults.apply();
        if (fault != null) {
            return ResponseEntity.status(fault).build();
        }
        return reach.expand(request)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT).build());
    }

    @DeleteMapping("/reach/{jobId}")
    public void forget(@PathVariable("jobId") String jobId) {
        reach.forget(jobId);
    }

    @GetMapping("/faults")
    public WorkerFaults.Settings faults() {
        return faults.settings();
    }

    /** Exemple : POST /worker/faults?down=true, ou ?delayMs=3000, ou ?failureRate=0.3 */
    @PostMapping("/faults")
    public WorkerFaults.Settings updateFaults(@RequestParam(name = "delayMs", required = false) Long delayMs,
                                              @RequestParam(name = "failureRate", required = false) Double failureRate,
                                              @RequestParam(name = "down", required = false) Boolean down) {
        return faults.update(delayMs, failureRate, down);
    }
}
