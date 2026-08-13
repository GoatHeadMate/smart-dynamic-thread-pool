package com.YJ1ng.threadpool.healing.contract;

import java.time.Instant;

/** 策略层审计摘要；不记录原始业务 Key、模型密钥或完整证据内容。 */
public record PolicyDecisionRecord(
        String policyDecisionId,
        String incidentId,
        HealingMode mode,
        boolean executionAllowed,
        RecoveryActionType action,
        String reason,
        Instant decidedAt) {
}
