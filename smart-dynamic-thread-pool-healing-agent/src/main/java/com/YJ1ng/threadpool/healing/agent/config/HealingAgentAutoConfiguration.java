package com.YJ1ng.threadpool.healing.agent.config;

import com.YJ1ng.threadpool.healing.agent.AgentScopeHealingPlanAgent;
import com.YJ1ng.threadpool.healing.agent.HealingDecisionService;
import com.YJ1ng.threadpool.healing.agent.HealingPlanAgent;
import com.YJ1ng.threadpool.healing.agent.store.HealingEvidenceStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/** 控制面 AgentScope 2.0 适配层自动装配；不依赖业务 JVM 的 starter。 */
@AutoConfiguration
@EnableConfigurationProperties(HealingAgentProperties.class)
public class HealingAgentAutoConfiguration {

    @Bean
    HealingEvidenceStore healingEvidenceStore(HealingAgentProperties properties) {
        return new HealingEvidenceStore(properties.getMaxEvidenceItems(), properties.getEvidenceTtl());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(HealingPlanAgent.class)
    AgentScopeHealingPlanAgent healingPlanAgent(HealingAgentProperties properties,
                                                HealingEvidenceStore store) {
        return new AgentScopeHealingPlanAgent(properties, store);
    }

    @Bean
    HealingDecisionService healingDecisionService(HealingPlanAgent planAgent,
                                                   HealingAgentProperties properties,
                                                   HealingEvidenceStore store) {
        return new HealingDecisionService(planAgent, properties, store);
    }
}
