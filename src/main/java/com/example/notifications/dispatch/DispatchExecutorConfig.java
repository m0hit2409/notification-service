package com.example.notifications.dispatch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

@Configuration
@EnableScheduling
public class DispatchExecutorConfig {

    @Bean
    public ThreadPoolTaskExecutor dispatchExecutor(
            @Value("${dispatch.core-pool-size}") int corePoolSize,
            @Value("${dispatch.max-pool-size}") int maxPoolSize,
            @Value("${dispatch.queue-capacity}") int queueCapacity) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(corePoolSize);
        executor.setMaxPoolSize(maxPoolSize);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix("dispatch-");
        // Defensive fallback only - queueCapacity is sized so this shouldn't trigger in practice
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
