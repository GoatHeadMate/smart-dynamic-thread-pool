package com.YJ1ng.threadpool.healing.contract.security;

import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

/** 跨进程命令签名的无框架实现；控制面和探针必须共享同一 canonical 规则。 */
public final class RecoveryCommandSignature {

    private static final String HMAC = "HmacSHA256";

    private RecoveryCommandSignature() {
    }

    public static String sign(String secret, RecoveryCommand command) {
        String normalizedSecret = normalizeSecret(secret);
        if (normalizedSecret.isEmpty()) {
            throw new IllegalStateException("command signing secret is not configured");
        }
        try {
            Mac mac = Mac.getInstance(HMAC);
            mac.init(new SecretKeySpec(normalizedSecret.getBytes(StandardCharsets.UTF_8), HMAC));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(canonical(command).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception failure) {
            throw new IllegalStateException("unable to calculate command signature", failure);
        }
    }

    public static boolean matches(String secret, RecoveryCommand command) {
        if (command == null || command.getSignature() == null
                || normalizeSecret(secret).isEmpty()) {
            return false;
        }
        String expected = sign(secret, command);
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                command.getSignature().getBytes(StandardCharsets.US_ASCII));
    }

    public static String canonical(RecoveryCommand command) {
        if (command == null) {
            return "";
        }
        StringBuilder value = new StringBuilder();
        append(value, command.getCommandId());
        append(value, command.getIncidentId());
        append(value, command.getApplication());
        append(value, command.getInstanceId());
        append(value, command.getPoolName());
        append(value, command.getAction() == null ? null : command.getAction().name());
        append(value, Long.toString(command.getExpectedConfigVersion()));
        append(value, instant(command.getIssuedAt()));
        append(value, instant(command.getExpiresAt()));
        append(value, command.getPolicyDecisionId());
        Map<String, String> parameters = command.getParameters() == null
                ? Map.of() : new TreeMap<>(command.getParameters());
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            append(value, entry.getKey());
            append(value, entry.getValue());
        }
        return value.toString();
    }

    private static void append(StringBuilder builder, String value) {
        String normalized = value == null ? "" : value;
        builder.append(normalized.length()).append(':').append(normalized).append('|');
    }

    private static String instant(Instant value) {
        return value == null ? null : value.toString();
    }

    private static String normalizeSecret(String secret) {
        return secret == null ? "" : secret.trim();
    }
}
