package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

/** 控制面给探针的决策；command 为空表示只观察、人工审批或策略拒绝。 */
public record RecoveryDecision(
        RecoveryPlan plan,
        RecoveryCommand command,
        String policyDecisionId,
        HealingMode mode,
        boolean executionAllowed,
        String decisionReason,
        Instant decidedAt) {
}
