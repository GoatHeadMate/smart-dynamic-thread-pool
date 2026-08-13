package com.YJ1ng.threadpool.healing.contract;

/** 控制面运行模式；默认 OBSERVE，只有显式配置才允许自动执行。 */
public enum HealingMode {
    OBSERVE,
    ASSISTED,
    SAFE_AUTO,
    GUARDED_AUTO;

    public boolean allowsAutomaticExecution() {
        return this == SAFE_AUTO || this == GUARDED_AUTO;
    }
}
