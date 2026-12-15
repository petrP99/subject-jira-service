package com.example.subject.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.client.RestClient;

/**
 * Настраивает HTTP-клиент Jira и планировщик доставки.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties({JiraProperties.class, OutboxProperties.class})
public class JiraConfiguration {

    @Bean
    RestClient jiraRestClient(RestClient.Builder builder, JiraProperties jira) {
        return builder.baseUrl(jira.baseUrl().toString()).build();
    }

    @Bean
    ThreadPoolTaskScheduler jiraScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("subject-jira-");
        return scheduler;
    }
}
