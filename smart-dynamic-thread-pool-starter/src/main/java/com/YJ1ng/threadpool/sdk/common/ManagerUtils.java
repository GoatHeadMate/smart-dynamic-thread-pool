package com.YJ1ng.threadpool.sdk.common;

import com.YJ1ng.threadpool.sdk.domain.TaskOptions;
import org.slf4j.MDC;

import java.util.Locale;
import java.util.Map;

/** 管理器内部的静态工具方法。 */
public final class ManagerUtils {

    private ManagerUtils() {
    }

    public static String normalizePoolName(String value) {
        String result = trimToNull(value);
        if (result == null) {
            throw new IllegalArgumentException("poolName must not be blank");
        }
        return result.toLowerCase(Locale.ROOT);
    }

    public static String trimToDefault(String value, String defaultValue) {
        String result = trimToNull(value);
        return result == null ? defaultValue : result;
    }

    public static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() == 0 ? null : trimmed;
    }

    public static long resolveTimeout(TaskOptions options, long defaultTimeoutMillis) {
        long timeout = options.getTimeoutMillis() == null
                ? defaultTimeoutMillis
                : options.getTimeoutMillis().longValue();
        if (timeout < 0L) {
            throw new IllegalArgumentException("timeoutMillis must be greater than or equal to zero");
        }
        return timeout;
    }

    public static long deadlineAfterMillis(long millis) {
        long nanos = Math.max(0L, millis) * 1_000_000L;
        long now = System.nanoTime();
        long deadline = now + nanos;
        return nanos > 0L && deadline < now ? Long.MAX_VALUE : deadline;
    }

    public static Map<String, String> copyMdc() {
        return MDC.getCopyOfContextMap();
    }

    public static void applyMdc(Map<String, String> context) {
        if (context == null || context.isEmpty()) {
            MDC.clear();
        } else {
            MDC.setContextMap(context);
        }
    }

    public static void rethrowUnchecked(Throwable failure) {
        if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        }
        if (failure instanceof Error) {
            throw (Error) failure;
        }
        if (failure != null) {
            throw new IllegalStateException("smart internal action threw checked exception", failure);
        }
    }
}
