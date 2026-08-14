package com.YJ1ng.threadpool.healing.agent.runtime.context;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Immutable, call-scoped identity plus bounded counters for one Harness diagnosis.
 *
 * <p>The object is placed in AgentScope {@code RuntimeContext}. It is never exposed as a model
 * argument, so read tools cannot be redirected to another incident by model-supplied input.
 */
public final class HealingCallContext {

    private final String incidentId;
    private final boolean structuredOutput;
    private final int maxModelCalls;
    private final int maxToolCalls;
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final AtomicInteger toolCalls = new AtomicInteger();

    public HealingCallContext(String incidentId,
                              boolean structuredOutput,
                              int maxModelCalls,
                              int maxToolCalls) {
        this.incidentId = incidentId;
        this.structuredOutput = structuredOutput;
        this.maxModelCalls = maxModelCalls;
        this.maxToolCalls = maxToolCalls;
    }

    public String incidentId() {
        return incidentId;
    }

    public boolean structuredOutput() {
        return structuredOutput;
    }

    public boolean tryConsumeModelCall() {
        return modelCalls.incrementAndGet() <= maxModelCalls;
    }

    public boolean tryConsumeToolCalls(int count) {
        if (count <= 0) {
            return true;
        }
        return toolCalls.addAndGet(count) <= maxToolCalls;
    }

    public int modelCalls() {
        return modelCalls.get();
    }

    public int toolCalls() {
        return toolCalls.get();
    }
}
