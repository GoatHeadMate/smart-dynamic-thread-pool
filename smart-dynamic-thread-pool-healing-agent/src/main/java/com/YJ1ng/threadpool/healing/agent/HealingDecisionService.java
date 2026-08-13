package com.YJ1ng.threadpool.healing.agent;

import com.YJ1ng.threadpool.healing.agent.config.HealingAgentProperties;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.PolicyDecisionRecord;
import com.YJ1ng.threadpool.healing.contract.RecoveryDecision;
import com.YJ1ng.threadpool.healing.contract.RecoveryPlan;
import reactor.core.publisher.Mono;

/** 诊断与策略之间的异步边界；策略负责签名，AgentScope 永远不直接执行命令。 */
public final class HealingDecisionService {

    private final HealingPlanAgent planAgent;
    private final RecoveryPolicyEngine policyEngine;
    private final HealingEvidenceStore store;

    public HealingDecisionService(HealingPlanAgent planAgent,
                                  HealingAgentProperties properties,
                                  HealingEvidenceStore store) {
        this.planAgent = planAgent;
        this.policyEngine = new RecoveryPolicyEngine(properties);
        this.store = store;
    }

    public Mono<RecoveryDecision> decide(EvidenceBundle evidence) {
        return planAgent.diagnose(evidence)
                .map(plan -> policyEngine.decide(evidence, plan))
                .doOnNext(decision -> recordDecision(evidence, decision));
    }

    private void recordDecision(EvidenceBundle evidence, RecoveryDecision decision) {
        store.recordDecision(new PolicyDecisionRecord(
                decision.policyDecisionId(),
                evidence == null || evidence.incident() == null
                        ? null : evidence.incident().incidentId(),
                decision.mode(),
                decision.executionAllowed(),
                decision.command() == null ? null : decision.command().getAction(),
                decision.decisionReason(),
                decision.decidedAt()));
    }
}
