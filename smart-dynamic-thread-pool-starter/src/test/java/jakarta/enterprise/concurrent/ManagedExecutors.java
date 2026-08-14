package jakarta.enterprise.concurrent;

/** 测试类路径中的 Jakarta Concurrency API 替身。 */
public final class ManagedExecutors {
    public static volatile boolean shutdown;

    private ManagedExecutors() {
    }

    public static boolean isCurrentThreadShutdown() {
        return shutdown;
    }
}
