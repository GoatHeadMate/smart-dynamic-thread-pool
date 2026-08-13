package com.YJ1ng.threadpool.healing.probe.security;

import com.YJ1ng.threadpool.healing.contract.RecoveryActionType;
import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.security.RecoveryCommandSignature;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RecoveryCommandVerifierTest {

    @Test
    void verifiesSignedUnexpiredCommandAndRejectsTampering() {
        RecoveryCommandVerifier verifier = new RecoveryCommandVerifier("test-secret");
        RecoveryCommand command = command(Instant.parse("2026-08-13T12:00:00Z"),
                Instant.parse("2026-08-13T12:01:00Z"));
        command.setSignature(verifier.sign(command));

        assertThat(verifier.verify(command, "test-app", "test-instance",
                Instant.parse("2026-08-13T12:00:10Z"))).isTrue();
        assertThat(RecoveryCommandSignature.matches("test-secret", command)).isTrue();

        command.setParameters(Map.of("mode", "tampered"));
        assertThat(verifier.verify(command, "test-app", "test-instance",
                Instant.parse("2026-08-13T12:00:10Z"))).isFalse();
    }

    @Test
    void rejectsExpiredOrUnsignedCommand() {
        RecoveryCommandVerifier verifier = new RecoveryCommandVerifier("test-secret");
        RecoveryCommand expired = command(Instant.parse("2026-08-13T11:00:00Z"),
                Instant.parse("2026-08-13T11:01:00Z"));

        assertThat(verifier.verify(expired, "test-app", "test-instance",
                Instant.parse("2026-08-13T12:00:00Z"))).isFalse();
        assertThat(new RecoveryCommandVerifier("").verify(expired, "test-app", "test-instance",
                Instant.parse("2026-08-13T11:00:10Z"))).isFalse();
    }

    private static RecoveryCommand command(Instant issued, Instant expires) {
        RecoveryCommand command = new RecoveryCommand();
        command.setCommandId("command-1");
        command.setIncidentId("incident-1");
        command.setApplication("test-app");
        command.setInstanceId("test-instance");
        command.setPoolName("worker");
        command.setAction(RecoveryActionType.SET_ADMISSION_PAUSED);
        command.setParameters(Map.of("mode", "paused"));
        command.setExpectedConfigVersion(1L);
        command.setIssuedAt(issued);
        command.setExpiresAt(expires);
        command.setPolicyDecisionId("policy-1");
        return command;
    }
}
