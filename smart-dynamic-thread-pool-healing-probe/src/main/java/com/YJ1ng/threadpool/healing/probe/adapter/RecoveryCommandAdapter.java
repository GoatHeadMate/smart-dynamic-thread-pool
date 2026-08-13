package com.YJ1ng.threadpool.healing.probe.adapter;

import com.YJ1ng.threadpool.healing.contract.CommandStatus;
import com.YJ1ng.threadpool.healing.contract.RecoveryActionType;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommandResult;
import com.YJ1ng.threadpool.healing.probe.config.HealingProbeProperties;
import com.YJ1ng.threadpool.healing.probe.security.RecoveryCommandVerifier;
import com.YJ1ng.threadpool.sdk.service.DynamicThreadPoolRecoveryControl;
import com.YJ1ng.threadpool.sdk.service.RecoveryAction;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionRequest;
import com.YJ1ng.threadpool.sdk.service.RecoveryActionResult;

import java.time.Instant;
import java.util.Map;

/** 将跨进程契约映射为 starter 的有限动作，拒绝外部 drain/restart。 */
public final class RecoveryCommandAdapter {

    private final DynamicThreadPoolRecoveryControl control;
    private final HealingProbeProperties properties;
    private final RecoveryCommandVerifier verifier;

    public RecoveryCommandAdapter(DynamicThreadPoolRecoveryControl control,
                                  HealingProbeProperties properties,
                                  RecoveryCommandVerifier verifier) {
        this.control = control;
        this.properties = properties;
        this.verifier = verifier;
    }

    public RecoveryCommandResult execute(RecoveryCommand command) {
        Instant now = Instant.now();
        if (!verifier.verify(command, properties.getApplication(), properties.getInstanceId(), now)) {
            return rejected(command, CommandStatus.REJECTED, "COMMAND_AUTH_FAILED",
                    "command signature, target or validity window is invalid");
        }
        if (command.getAction() == RecoveryActionType.REQUEST_INSTANCE_DRAIN
                || command.getAction() == RecoveryActionType.REQUEST_INSTANCE_RESTART
                || command.getAction() == RecoveryActionType.NO_ACTION
                || command.getAction() == RecoveryActionType.ESCALATE_TO_HUMAN) {
            return rejected(command, CommandStatus.REJECTED, "ACTION_NOT_LOCAL",
                    "instance lifecycle actions require an external deployment adapter");
        }
        try {
            RecoveryActionRequest request = toRequest(command);
            RecoveryActionResult result = control.executeRecoveryAction(request);
            return new RecoveryCommandResult(command.getCommandId(), toContractStatus(result.status()),
                    result.reasonCode(), result.message(), result.configVersionBefore(),
                    result.configVersionAfter(), result.completedAt());
        } catch (IllegalArgumentException failure) {
            return rejected(command, CommandStatus.REJECTED, "COMMAND_MAPPING_FAILED", failure.getMessage());
        } catch (RuntimeException failure) {
            return rejected(command, CommandStatus.FAILED, "COMMAND_EXECUTION_FAILED", failure.toString());
        }
    }

    private RecoveryActionRequest toRequest(RecoveryCommand command) {
        RecoveryAction action = RecoveryAction.valueOf(command.getAction().name());
        Map<String, String> parameters = command.getParameters() == null ? Map.of() : command.getParameters();
        RecoveryActionRequest.Builder builder = RecoveryActionRequest.builder(action)
                .commandId(command.getCommandId())
                .poolName(command.getPoolName())
                .expectedConfigVersion(command.getExpectedConfigVersion())
                .parameters(parameters);
        if (parameters.containsKey("taskKeyHash")) {
            builder.taskKeyHash(parameters.get("taskKeyHash"));
        }
        if (parameters.containsKey("coreSize")) {
            builder.coreSize(parseInt(parameters, "coreSize"));
        }
        if (parameters.containsKey("maxSize")) {
            builder.maxSize(parseInt(parameters, "maxSize"));
        }
        if (parameters.containsKey("queueCapacity")) {
            builder.queueCapacity(parseInt(parameters, "queueCapacity"));
        }
        if (parameters.containsKey("ttlMillis")) {
            builder.ttlMillis(parseLong(parameters, "ttlMillis"));
        }
        if (parameters.containsKey("overdueMillis")) {
            builder.overdueMillis(parseLong(parameters, "overdueMillis"));
        }
        return builder.build();
    }

    private static int parseInt(Map<String, String> parameters, String key) {
        try {
            return Integer.parseInt(parameters.get(key));
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException(key + " must be an integer", failure);
        }
    }

    private static long parseLong(Map<String, String> parameters, String key) {
        try {
            return Long.parseLong(parameters.get(key));
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException(key + " must be a long", failure);
        }
    }

    private static CommandStatus toContractStatus(RecoveryActionResult.ActionStatus status) {
        return CommandStatus.valueOf(status.name());
    }

    private static RecoveryCommandResult rejected(RecoveryCommand command,
                                                  CommandStatus status,
                                                  String reason,
                                                  String message) {
        return new RecoveryCommandResult(command == null ? null : command.getCommandId(), status,
                reason, message, 0L, 0L, Instant.now());
    }
}
