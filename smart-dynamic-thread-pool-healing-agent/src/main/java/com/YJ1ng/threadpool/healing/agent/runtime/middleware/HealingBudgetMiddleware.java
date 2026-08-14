package com.YJ1ng.threadpool.healing.agent.runtime.middleware;

import com.YJ1ng.threadpool.healing.agent.runtime.context.HealingCallContext;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import reactor.core.publisher.Flux;

import java.util.function.Function;

/** Per-diagnosis model/tool call budget independent of AgentScope retry defaults. */
public final class HealingBudgetMiddleware implements MiddlewareBase {

    @Override
    public Flux<AgentEvent> onModelCall(Agent agent,
                                        RuntimeContext context,
                                        ModelCallInput input,
                                        Function<ModelCallInput, Flux<AgentEvent>> next) {
        HealingCallContext callContext = callContext(context);
        if (callContext != null && !callContext.tryConsumeModelCall()) {
            return Flux.error(new IllegalStateException("healing model-call budget exceeded"));
        }
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onActing(Agent agent,
                                    RuntimeContext context,
                                    ActingInput input,
                                    Function<ActingInput, Flux<AgentEvent>> next) {
        HealingCallContext callContext = callContext(context);
        int count = input == null || input.toolCalls() == null ? 0 : input.toolCalls().size();
        if (callContext != null && !callContext.tryConsumeToolCalls(count)) {
            return Flux.error(new IllegalStateException("healing tool-call budget exceeded"));
        }
        return next.apply(input);
    }

    private static HealingCallContext callContext(RuntimeContext context) {
        return context == null ? null : context.get(HealingCallContext.class);
    }
}
