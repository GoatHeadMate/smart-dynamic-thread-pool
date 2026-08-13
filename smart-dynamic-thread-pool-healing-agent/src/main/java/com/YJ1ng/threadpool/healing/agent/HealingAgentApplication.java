package com.YJ1ng.threadpool.healing.agent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** 独立控制面进程入口；生产环境应置于与业务 JVM 分离的网络和权限边界。 */
@SpringBootApplication
public class HealingAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(HealingAgentApplication.class, args);
    }
}
