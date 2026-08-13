package com.YJ1ng.threadpool.healing.probe.web;

import com.YJ1ng.threadpool.healing.contract.Incident;
import com.YJ1ng.threadpool.healing.contract.ProbeSnapshot;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommandResult;
import com.YJ1ng.threadpool.healing.probe.HealingProbeService;
import com.YJ1ng.threadpool.healing.probe.adapter.RecoveryCommandAdapter;
import com.YJ1ng.threadpool.healing.probe.store.HealingProbeSnapshotStore;
import com.YJ1ng.threadpool.sdk.domain.RunningTaskSnapshot;
import com.YJ1ng.threadpool.sdk.domain.ThreadStackSnapshot;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 内部管理端点；必须由应用网关或 service-to-service 身份认证保护。 */
@RestController
@RequestMapping("/internal/thread-pool-healing")
public class HealingProbeController {

    private final HealingProbeService service;
    private final HealingProbeSnapshotStore store;
    private final RecoveryCommandAdapter commandAdapter;

    public HealingProbeController(HealingProbeService service,
                                  HealingProbeSnapshotStore store,
                                  RecoveryCommandAdapter commandAdapter) {
        this.service = service;
        this.store = store;
        this.commandAdapter = commandAdapter;
    }

    @GetMapping("/snapshot")
    public ResponseEntity<ProbeSnapshot> snapshot() {
        ProbeSnapshot snapshot = store.latest();
        return snapshot == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(snapshot);
    }

    @PostMapping("/sample")
    public ProbeSnapshot sampleNow() {
        return service.sampleNow();
    }

    @GetMapping("/incidents")
    public List<Incident> incidents() {
        return store.incidents();
    }

    @GetMapping("/incidents/{incidentId}")
    public ResponseEntity<Incident> incident(@PathVariable String incidentId) {
        Incident incident = store.findIncident(incidentId);
        return incident == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(incident);
    }

    @GetMapping("/pools/{poolName}/tasks")
    public List<RunningTaskSnapshot> tasks(@PathVariable String poolName,
                                           @RequestParam(defaultValue = "100") int limit) {
        return service.runningTasks(poolName, limit);
    }

    @GetMapping("/pools/{poolName}/stacks")
    public List<ThreadStackSnapshot> stacks(@PathVariable String poolName,
                                            @RequestParam(defaultValue = "64") int depth) {
        return service.threadStacks(poolName, depth);
    }

    @PostMapping("/commands")
    public RecoveryCommandResult command(@RequestBody RecoveryCommand command) {
        return commandAdapter.execute(command);
    }
}
