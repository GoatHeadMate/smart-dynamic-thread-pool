package com.YJ1ng.threadpool.healing.probe.security;

import com.YJ1ng.threadpool.healing.contract.RecoveryCommand;
import com.YJ1ng.threadpool.healing.contract.security.RecoveryCommandSignature;

import java.time.Instant;

/** HMAC 命令验签；空密钥直接失败关闭，不允许以“未配置”代替授权。 */
public final class RecoveryCommandVerifier {

    private final String secret;

    public RecoveryCommandVerifier(String secret) {
        this.secret = secret == null ? "" : secret.trim();
    }

    public boolean verify(RecoveryCommand command,
                          String expectedApplication,
                          String expectedInstanceId,
                          Instant now) {
        if (secret.isEmpty() || command == null || command.getSignature() == null
                || command.getAction() == null || command.getCommandId() == null
                || !equals(expectedApplication, command.getApplication())
                || !equals(expectedInstanceId, command.getInstanceId())
                || command.getIssuedAt() == null || command.getExpiresAt() == null
                || command.getExpiresAt().isBefore(now)
                || command.getIssuedAt().isAfter(now.plusSeconds(30))) {
            return false;
        }
        return RecoveryCommandSignature.matches(secret, command);
    }

    public String sign(RecoveryCommand command) {
        if (secret.isEmpty()) {
            throw new IllegalStateException("command signing secret is not configured");
        }
        return RecoveryCommandSignature.sign(secret, command);
    }

    private static boolean equals(String expected, String actual) {
        return expected != null && expected.equals(actual);
    }
}
