package com.lili.rag.ocr.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** OCR 模块配置装配。 */
@Configuration
@EnableConfigurationProperties(OcrProperties.class)
public class OcrConfiguration {

    /** 多模型并行识别线程池。 */
    @Bean(destroyMethod = "shutdown")
    public ExecutorService ocrRecognitionExecutor(OcrProperties properties) {
        OcrProperties.Executor executor = properties.getExecutor();
        return new ThreadPoolExecutor(
                executor.getCorePoolSize(),
                executor.getMaxPoolSize(),
                60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(executor.getQueueCapacity()),
                r -> {
                    Thread t = new Thread(r, "lili-ocr-");
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.CallerRunsPolicy());
    }
}
