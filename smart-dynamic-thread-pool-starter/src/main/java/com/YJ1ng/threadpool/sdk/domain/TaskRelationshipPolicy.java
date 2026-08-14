package com.YJ1ng.threadpool.sdk.domain;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 父子任务作用域与阻塞等待方向策略。 */
public final class TaskRelationshipPolicy {

    private static final TaskRelationshipPolicy DISABLED =
            new TaskRelationshipPolicy(false, false, Collections.<String>emptySet());

    private final boolean parentChildScopeEnabled;
    private final boolean blockingWaitProtectionEnabled;
    private final Set<String> allowedWaitDirections;

    private TaskRelationshipPolicy(boolean parentChildScopeEnabled,
                                   boolean blockingWaitProtectionEnabled,
                                   Set<String> allowedWaitDirections) {
        this.parentChildScopeEnabled = parentChildScopeEnabled;
        this.blockingWaitProtectionEnabled = blockingWaitProtectionEnabled;
        this.allowedWaitDirections = allowedWaitDirections;
    }

    public static TaskRelationshipPolicy disabled() {
        return DISABLED;
    }

    /**
     * @param directions 方向格式为 {@code sourcePool->targetPool}
     */
    public static TaskRelationshipPolicy of(boolean parentChildScopeEnabled,
                                            boolean blockingWaitProtectionEnabled,
                                            List<String> directions) {
        Set<String> normalized = new LinkedHashSet<String>();
        if (directions != null) {
            for (String direction : directions) {
                if (direction == null || direction.trim().isEmpty()) {
                    continue;
                }
                String[] parts = direction.split("->", -1);
                if (parts.length != 2 || parts[0].trim().isEmpty() || parts[1].trim().isEmpty()) {
                    throw new IllegalArgumentException(
                            "wait direction must use sourcePool->targetPool: " + direction);
                }
                normalized.add(key(parts[0], parts[1]));
            }
        }
        return new TaskRelationshipPolicy(parentChildScopeEnabled,
                blockingWaitProtectionEnabled,
                Collections.unmodifiableSet(normalized));
    }

    public boolean isParentChildScopeEnabled() {
        return parentChildScopeEnabled;
    }

    public boolean isBlockingWaitProtectionEnabled() {
        return blockingWaitProtectionEnabled;
    }

    public boolean requiresTaskContext() {
        return parentChildScopeEnabled || blockingWaitProtectionEnabled;
    }

    public boolean allowsWait(String sourcePool, String targetPool) {
        return allowedWaitDirections.contains(key(sourcePool, targetPool));
    }

    public Set<String> getAllowedWaitDirections() {
        return allowedWaitDirections;
    }

    private static String key(String sourcePool, String targetPool) {
        return sourcePool.trim().toLowerCase(Locale.ROOT) + "->"
                + targetPool.trim().toLowerCase(Locale.ROOT);
    }
}
