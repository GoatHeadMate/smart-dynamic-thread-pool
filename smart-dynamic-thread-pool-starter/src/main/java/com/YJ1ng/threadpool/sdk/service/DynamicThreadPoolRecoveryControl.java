package com.YJ1ng.threadpool.sdk.service;

/** 面向策略引擎的受控恢复接口；实现方必须自行做边界、幂等和版本校验。 */
public interface DynamicThreadPoolRecoveryControl {

    RecoveryActionResult executeRecoveryAction(RecoveryActionRequest request);
}
