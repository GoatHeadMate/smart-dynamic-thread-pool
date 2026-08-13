package com.YJ1ng.threadpool.healing.agent;

import com.YJ1ng.threadpool.healing.contract.EvidenceBundle;
import com.YJ1ng.threadpool.healing.contract.RecoveryPlan;
import reactor.core.publisher.Mono;

/** 诊断代理接口；返回结构化候选计划，不暴露控制执行器。 */
public interface HealingPlanAgent {

    Mono<RecoveryPlan> diagnose(EvidenceBundle evidence);
}
