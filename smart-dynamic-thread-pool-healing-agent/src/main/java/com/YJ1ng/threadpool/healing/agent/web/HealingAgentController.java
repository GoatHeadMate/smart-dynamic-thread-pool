package com.YJ1ng.threadpool.healing.agent.web;

import com.YJ1ng.threadpool.healing.agent.HealingPlanAgent;
import com.YJ1ng.threadpool.healing.agent.HealingDecisionService;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.PolicyDecisionRecord;
import com.YJ1ng.threadpool.healing.contract.RecoveryPlan;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** 控制面诊断入口；不提供命令执行 API。 */
@RestController
@RequestMapping("/internal/thread-pool-healing")
public class HealingAgentController {

    private final HealingPlanAgent agent;
    private final HealingDecisionService decisionService;
    private final HealingEvidenceStore store;

    public HealingAgentController(HealingPlanAgent agent,
                                  HealingDecisionService decisionService,
                                  HealingEvidenceStore store) {
        this.agent = agent;
        this.decisionService = decisionService;
        this.store = store;
    }

    @PostMapping("/diagnose")
    public Mono<RecoveryPlan> diagnose(@RequestBody EvidenceBundle evidence) {
        return agent.diagnose(evidence);
    }

    @PostMapping("/decide")
    public Mono<com.YJ1ng.threadpool.healing.contract.RecoveryDecision> decide(
            @RequestBody EvidenceBundle evidence) {
        return decisionService.decide(evidence);
    }

    @GetMapping("/capabilities")
    public Capabilities capabilities() {
        return new Capabilities(true, false,
                "AgentScope Java 2.0.1 HarnessAgent read-only diagnosis plus signed policy decisions; execution remains in probes");
    }

    @GetMapping("/decisions")
    public java.util.List<PolicyDecisionRecord> decisions(
            @RequestParam(required = false) String incidentId) {
        return store.decisions(incidentId);
    }

    public record Capabilities(boolean diagnosis, boolean directExecution, String description) {
    }
}
