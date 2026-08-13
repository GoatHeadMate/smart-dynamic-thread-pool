package com.YJ1ng.threadpool.sdk.service;

import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;

import java.util.List;

/**
 * 动态线程池服务接口，向上层（管理台、上报、监听器）提供查询与调整能力。
 */
public interface IDynamicThreadPoolService {

    List<ThreadPoolConfigEntity> queryThreadPoolList();

    ThreadPoolConfigEntity queryThreadPoolConfigByName(String threadPoolName);

    void updateThreadPoolConfig(ThreadPoolConfigEntity threadPoolConfigEntity);

    String getApplicationName();

    /** 启动完成后从注册中心恢复历史配置。 */
    void restoreFromRegistry();
}
