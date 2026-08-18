package com.lili.rag.common.config;

import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.aop.interceptor.SimpleAsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 全局 {@code @Async} 线程池配置。
 * <p>替换 Spring 默认的 {@code SimpleAsyncTaskExecutor}（每次调用新建线程、无上限），改为
 * 「有界核心/最大线程 + 有界队列 + CallerRuns 回压」的线程池，避免大量并发异步任务
 * （如聊天机器人 @厘里 的 {@code replyAsync}）导致线程无限增长、句柄与外部 API 争抢、最终资源耗尽。</p>
 * <p>本类为完整 {@code @Configuration}，{@link #getAsyncExecutor()} 内对 {@link #taskExecutor()}
 * 的调用会被 CGLIB 代理拦截而复用同一单例 Bean，不会重复创建线程池。</p>
 */
@Configuration
public class AsyncConfig implements AsyncConfigurer {

    /** 默认 {@code @Async} 执行器（Bean 名为 taskExecutor，Spring 异步基础设施默认按此名查找）。 */
    @Bean(name = "taskExecutor")
    public ThreadPoolTaskExecutor taskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(32);
        executor.setQueueCapacity(512);
        executor.setKeepAliveSeconds(60);
        executor.setAllowCoreThreadTimeOut(true);
        executor.setThreadNamePrefix("lili-async-");
        // 线程与队列都饱和时回压到调用线程执行，保证异步任务不被静默丢弃。
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        // 优雅停机：容器关闭时等待在途任务完成再释放线程。
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        executor.initialize();
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return taskExecutor();
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return new SimpleAsyncUncaughtExceptionHandler();
    }
}
