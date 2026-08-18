package com.lili.rag.assistant.support.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.ThreadPoolExecutor;

/**
 * 助手异步任务线程池配置。
 * <p>为长期记忆提取等异步任务提供有界线程池，避免 Spring 默认的
 * {@code SimpleAsyncTaskExecutor} 每调用新建线程导致的资源堆积。</p>
 * <p>队列满时采用 {@code CallerRunsPolicy}：由提交线程兜底执行，
 * 宁可短暂阻塞主链路也不丢弃提取任务（消息落库后同步兜底，安全可接受）。</p>
 */
@Configuration
public class AssistantAsyncConfig {

    /**
     * 长期记忆异步执行器。
     *
     * @param poolSize      核心线程数
     * @param queueCapacity 任务队列容量
     * @return 有界线程池执行器
     */
    @Bean("assistantMemoryExecutor")
    public TaskExecutor assistantMemoryExecutor(
            @Value("${assistant.long-term-memory.async-pool-size:4}") int poolSize,
            @Value("${assistant.long-term-memory.async-queue-capacity:200}") int queueCapacity
    ) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(poolSize);
        executor.setMaxPoolSize(poolSize * 2);
        executor.setQueueCapacity(queueCapacity);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("assistant-memory-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        executor.initialize();
        return executor;
    }
}
