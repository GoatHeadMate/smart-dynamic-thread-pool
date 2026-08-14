package com.YJ1ng.threadpool.healing.agent.runtime;

import com.YJ1ng.threadpool.healing.agent.HealingPlanAgent;

/**
 * Application-facing diagnosis port. The concrete AgentScope implementation is Harness-only;
 * policy and web layers depend on this port rather than on AgentScope classes.
 */
public interface HealingDiagnosisRuntime extends HealingPlanAgent, AutoCloseable {

    @Override
    void close();
}
