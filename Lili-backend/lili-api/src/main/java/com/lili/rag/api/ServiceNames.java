package com.lili.rag.api;

/**
 * 注册到 Nacos 的服务名常量。
 * <p>
 * Feign 的 {@code @FeignClient(name = ...)} 需要字面量常量，集中在此便于统一改名。
 * </p>
 */
public final class ServiceNames {

    private ServiceNames() {
    }

    public static final String IDENTITY = "lili-identity-service";
    public static final String KNOWLEDGE = "lili-knowledge-service";
    public static final String INGESTION = "lili-ingestion-service";
    public static final String RETRIEVAL = "lili-retrieval-service";
    public static final String QA = "lili-qa-service";
    public static final String METRICS = "lili-metrics-service";
}
