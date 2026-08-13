package com.YJ1ng.threadpool.sdk.domain;

/** Starter 面向探针的池快照，在原有 PoolSnapshot 上补充配置版本和准入状态。 */
public final class PoolHealingSnapshot {
    private final PoolSnapshot poolSnapshot;
    private final long configVersion;
    private final AdmissionMode admissionMode;

    public PoolHealingSnapshot(PoolSnapshot poolSnapshot,
                               long configVersion,
                               AdmissionMode admissionMode) {
        this.poolSnapshot = poolSnapshot;
        this.configVersion = configVersion;
        this.admissionMode = admissionMode;
    }

    public PoolSnapshot getPoolSnapshot() {
        return poolSnapshot;
    }

    public long getConfigVersion() {
        return configVersion;
    }

    public AdmissionMode getAdmissionMode() {
        return admissionMode;
    }
}
