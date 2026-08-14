package com.YJ1ng.threadpool.sdk.service.impl.monitor;

import java.util.concurrent.TimeUnit;

/** 周期巡检真正返回到执行边界的单调时钟心跳。 */
public final class MonitorHeartbeat {

    private volatile long lastCompletedNanos = System.nanoTime();

    public void markCompleted() {
        lastCompletedNanos = System.nanoTime();
    }

    public boolean isStalled(long nowNanos, long stallMillis) {
        return stallMillis > 0L
                && nowNanos - lastCompletedNanos > TimeUnit.MILLISECONDS.toNanos(stallMillis);
    }

    public long ageMillis(long nowNanos) {
        return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(nowNanos - lastCompletedNanos));
    }
}
