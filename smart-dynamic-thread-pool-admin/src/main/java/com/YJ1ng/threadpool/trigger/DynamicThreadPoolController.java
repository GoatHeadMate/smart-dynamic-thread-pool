package com.YJ1ng.threadpool.trigger;

import com.YJ1ng.threadpool.sdk.domain.model.entity.ThreadPoolConfigEntity;
import com.YJ1ng.threadpool.types.Response;
import org.redisson.api.RMap;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * 动态线程池管理台 REST 接口。
 */
@RestController
@CrossOrigin("*")
@RequestMapping("/api/v1/dynamic/thread/pool/")
public class DynamicThreadPoolController {

    private static final Logger log = LoggerFactory.getLogger(DynamicThreadPoolController.class);

    private static final String CONFIG_LIST_KEY = "THREAD_POOL_CONFIG_LIST_KEY";
    private static final String CONFIG_PARAMETER_KEY = "THREAD_POOL_CONFIG_PARAMETER_LIST_KEY";
    private static final String TOPIC_KEY = "DYNAMIC_THREAD_POOL_REDIS_TOPIC";

    private final RedissonClient redissonClient;

    public DynamicThreadPoolController(RedissonClient redissonClient) {
        this.redissonClient = redissonClient;
    }

    @RequestMapping(value = "query_thread_pool_list", method = RequestMethod.GET)
    public Response<List<ThreadPoolConfigEntity>> queryThreadPoolList() {
        try {
            RMap<String, ThreadPoolConfigEntity> cacheMap = redissonClient.getMap(CONFIG_LIST_KEY);
            List<ThreadPoolConfigEntity> entities = new ArrayList<ThreadPoolConfigEntity>(cacheMap.values());
            return Response.success(entities);
        } catch (Exception e) {
            log.error("query thread pool list error", e);
            return Response.error();
        }
    }

    @RequestMapping(value = "query_thread_pool_config", method = RequestMethod.GET)
    public Response<ThreadPoolConfigEntity> queryThreadPoolConfig(@RequestParam String appName,
                                                                  @RequestParam String threadPoolName) {
        try {
            String cacheKey = CONFIG_PARAMETER_KEY + "_" + appName + "_" + threadPoolName;
            ThreadPoolConfigEntity entity = redissonClient.<ThreadPoolConfigEntity>getBucket(cacheKey).get();
            return Response.success(entity);
        } catch (Exception e) {
            log.error("query thread pool config error", e);
            return Response.error();
        }
    }

    @RequestMapping(value = "update_thread_pool_config", method = RequestMethod.POST)
    public Response<Boolean> updateThreadPoolConfig(@RequestBody ThreadPoolConfigEntity request) {
        try {
            log.info("update thread pool config: {}", request);
            RTopic topic = redissonClient.getTopic(TOPIC_KEY + "_" + request.getAppName());
            topic.publish(request);
            return Response.success(true);
        } catch (Exception e) {
            log.error("update thread pool config error: {}", request, e);
            return Response.success(false);
        }
    }
}
