package com.YJ1ng.threadpool.sdk.service.impl.container;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 同时支持 Jakarta EE 与 Java EE {@code ManagedExecutors.isCurrentThreadShutdown()} 。
 */
public final class ManagedThreadShutdownProbe {

    private static final Logger LOGGER = LoggerFactory.getLogger(ManagedThreadShutdownProbe.class);
    private static final List<String> DEFAULT_TYPES = Arrays.asList(
            "jakarta.enterprise.concurrent.ManagedExecutors",
            "javax.enterprise.concurrent.ManagedExecutors");
    private static final AtomicBoolean FAILURE_LOGGED = new AtomicBoolean(false);
    private static final ManagedThreadShutdownProbe DEFAULT =
            new ManagedThreadShutdownProbe(DEFAULT_TYPES,
                    ManagedThreadShutdownProbe.class.getClassLoader());

    private final List<Method> probes;

    public ManagedThreadShutdownProbe(List<String> typeNames, ClassLoader classLoader) {
        List<Method> found = new ArrayList<Method>();
        for (String typeName : typeNames) {
            try {
                Class<?> type = Class.forName(typeName, false, classLoader);
                found.add(type.getMethod("isCurrentThreadShutdown"));
            } catch (ClassNotFoundException ignored) {
                // 可选 API；两个命名空间均不存在时交由 Spring 生命周期停机。
            } catch (ReflectiveOperationException | LinkageError failure) {
                logOnce(typeName, failure);
            }
        }
        this.probes = found;
    }

    public static ManagedThreadShutdownProbe defaultProbe() {
        return DEFAULT;
    }

    public boolean isCurrentThreadShutdown() {
        for (Method probe : probes) {
            try {
                if (Boolean.TRUE.equals(probe.invoke(null))) {
                    return true;
                }
            } catch (Throwable failure) {
                Throwable cause = failure instanceof InvocationTargetException
                        && failure.getCause() != null ? failure.getCause() : failure;
                if (cause instanceof ThreadDeath) {
                    throw (ThreadDeath) cause;
                }
                if (cause instanceof VirtualMachineError) {
                    throw (VirtualMachineError) cause;
                }
                logOnce(probe.getDeclaringClass().getName(), cause);
            }
        }
        return false;
    }

    public boolean isAvailable() {
        return !probes.isEmpty();
    }

    private static void logOnce(String typeName, Throwable failure) {
        if (FAILURE_LOGGED.compareAndSet(false, true)) {
            LOGGER.warn("managed thread shutdown probe is unavailable: type={}",
                    typeName, failure);
        }
    }
}
