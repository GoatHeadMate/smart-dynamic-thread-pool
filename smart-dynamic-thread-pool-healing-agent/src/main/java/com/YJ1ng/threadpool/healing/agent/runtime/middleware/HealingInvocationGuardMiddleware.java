package com.YJ1ng.threadpool.healing.agent.runtime.middleware;

import com.YJ1ng.threadpool.healing.agent.runtime.context.HealingCallContext;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/** Fail-closed guard for the final Harness tool surface and generated structured-output tool. */
public final class HealingInvocationGuardMiddleware implements MiddlewareBase {

    private static final String STRUCTURED_OUTPUT_TOOL = "generate_response";

    private final Set<String> allowedTools;

    public HealingInvocationGuardMiddleware(Set<String> allowedTools) {
        this.allowedTools = Set.copyOf(allowedTools);
    }

    @Override
    public Flux<AgentEvent> onReasoning(Agent agent,
                                        RuntimeContext context,
                                        ReasoningInput input,
                                        Function<ReasoningInput, Flux<AgentEvent>> next) {
        if (input != null && !isAllowedSchemas(input.tools(), context)) {
            return reject("model was given a tool outside the approved Harness surface");
        }
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onModelCall(Agent agent,
                                       RuntimeContext context,
                                       ModelCallInput input,
                                       Function<ModelCallInput, Flux<AgentEvent>> next) {
        if (input != null && !isAllowedSchemas(input.tools(), context)) {
            return reject("model call contained a tool outside the approved Harness surface");
        }
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onActing(Agent agent,
                                    RuntimeContext context,
                                    ActingInput input,
                                    Function<ActingInput, Flux<AgentEvent>> next) {
        if (input != null && input.toolCalls() != null) {
            for (ToolUseBlock call : input.toolCalls()) {
                if (call == null || !isAllowed(call.getName(), context)) {
                    return reject("model requested a tool outside the approved Harness surface");
                }
            }
        }
        return next.apply(input);
    }

    private boolean isAllowedSchemas(List<ToolSchema> schemas, RuntimeContext context) {
        if (schemas == null) {
            return true;
        }
        for (ToolSchema schema : schemas) {
            if (schema == null || !isAllowed(schema.getName(), context)) {
                return false;
            }
        }
        return true;
    }

    private boolean isAllowed(String toolName, RuntimeContext context) {
        if (allowedTools.contains(toolName)) {
            return true;
        }
        HealingCallContext callContext = context == null
                ? null : context.get(HealingCallContext.class);
        return STRUCTURED_OUTPUT_TOOL.equals(toolName)
                && callContext != null
                && callContext.structuredOutput();
    }

    private static Flux<AgentEvent> reject(String reason) {
        return Flux.error(new SecurityException(reason));
    }
}
