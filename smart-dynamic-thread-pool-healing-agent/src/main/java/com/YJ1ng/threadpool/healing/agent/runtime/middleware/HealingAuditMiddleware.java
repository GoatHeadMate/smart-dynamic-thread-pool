package com.YJ1ng.threadpool.healing.agent.runtime.middleware;

import com.YJ1ng.threadpool.healing.agent.runtime.context.HealingCallContext;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.function.Function;

/** Logs only bounded metadata; it never records prompts, tool arguments, or raw model output. */
public final class HealingAuditMiddleware implements MiddlewareBase {

    private static final Logger LOGGER = LoggerFactory.getLogger(HealingAuditMiddleware.class);

    @Override
    public Flux<AgentEvent> onModelCall(Agent agent,
                                        RuntimeContext context,
                                        ModelCallInput input,
                                        Function<ModelCallInput, Flux<AgentEvent>> next) {
        LOGGER.debug("AgentScope model call: incidentId={}, sessionId={}",
                incidentId(context), sessionId(context));
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onActing(Agent agent,
                                    RuntimeContext context,
                                    ActingInput input,
                                    Function<ActingInput, Flux<AgentEvent>> next) {
        List<String> names = input == null || input.toolCalls() == null
                ? List.of()
                : input.toolCalls().stream()
                .filter(java.util.Objects::nonNull)
                .map(ToolUseBlock::getName)
                .limit(8)
                .toList();
        LOGGER.debug("AgentScope tool call: incidentId={}, sessionId={}, tools={}",
                incidentId(context), sessionId(context), names);
        return next.apply(input);
    }

    private static String incidentId(RuntimeContext context) {
        HealingCallContext callContext = context == null
                ? null : context.get(HealingCallContext.class);
        return callContext == null ? "unknown" : callContext.incidentId();
    }

    private static String sessionId(RuntimeContext context) {
        return context == null ? null : context.getSessionId();
    }
}
