package com.YJ1ng.threadpool.sdk.config;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import javax.naming.InitialContext;
import javax.naming.NamingException;

/** JNDI lookup helpers shared by the core and optional registry auto-configuration. */
final class ManagedResourceLookup {

    private ManagedResourceLookup() {
    }

    static ThreadFactory threadFactory(String jndiName) {
        if (jndiName == null || jndiName.trim().isEmpty()) {
            return null;
        }
        InitialContext context = null;
        try {
            context = new InitialContext();
            Object candidate = context.lookup(jndiName);
            return candidate instanceof ThreadFactory ? (ThreadFactory) candidate : null;
        } catch (NamingException | RuntimeException ignored) {
            return null;
        } finally {
            close(context);
        }
    }

    static ScheduledExecutorService scheduledExecutor(String jndiName) {
        if (jndiName == null || jndiName.trim().isEmpty()) {
            return null;
        }
        InitialContext context = null;
        try {
            context = new InitialContext();
            Object candidate = context.lookup(jndiName);
            return candidate instanceof ScheduledExecutorService
                    ? (ScheduledExecutorService) candidate : null;
        } catch (NamingException | RuntimeException ignored) {
            return null;
        } finally {
            close(context);
        }
    }

    private static void close(InitialContext context) {
        if (context == null) {
            return;
        }
        try {
            context.close();
        } catch (NamingException ignored) {
            // Lookup cleanup must not prevent the local fallback.
        }
    }
}
