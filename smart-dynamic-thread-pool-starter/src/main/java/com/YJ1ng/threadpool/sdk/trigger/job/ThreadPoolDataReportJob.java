package com.YJ1ng.threadpool.sdk.trigger.job;

import com.YJ1ng.threadpool.sdk.service.IDynamicThreadPoolService;
import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;
import com.YJ1ng.threadpool.sdk.register.IRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;

/**
 * 线程池数据定时上报任务。
 */
public class ThreadPoolDataReportJob {

    private final Logger logger = LoggerFactory.getLogger(ThreadPoolDataReportJob.class);

    private final IDynamicThreadPoolService dynamicThreadPoolService;
    private final IRegistry registry;

    public ThreadPoolDataReportJob(IDynamicThreadPoolService dynamicThreadPoolService,
                                   IRegistry registry) {
        this.dynamicThreadPoolService = dynamicThreadPoolService;
        this.registry = registry;
    }

    @Scheduled(cron = "0/20 * * * * ?")
    public void execReportThreadPoolList() {
        try {
            List<ThreadPoolConfigEntity> entities = dynamicThreadPoolService.queryThreadPoolList();
            registry.reportThreadPool(entities);
            for (ThreadPoolConfigEntity entity : entities) {
                registry.reportThreadPoolConfigParameter(entity);
            }
            logger.info("dynamic thread pool reported: {}", entities);
        } catch (RuntimeException failure) {
            // Reporting is best-effort. A Redis outage must not disable the scheduler
            // or make the application context regard the periodic task as failed.
            logger.warn("dynamic thread pool report skipped: {}", failure.toString());
        }
    }
}
