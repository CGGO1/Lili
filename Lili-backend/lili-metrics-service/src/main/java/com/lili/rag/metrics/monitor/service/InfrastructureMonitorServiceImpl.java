package com.lili.rag.metrics.monitor.service;

import com.lili.rag.metrics.monitor.MonitorProperties;
import com.lili.rag.metrics.monitor.model.vo.InfrastructureComponentVO;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 逐个探活 docker 内的中间件，把「看不见的使用结果」聚合为统一状态。
 * <p>
 * 每个组件独立 try/catch：单点故障不影响其它组件的诊断。探活失败统一标记为 DOWN
 * 并把异常信息带回到 {@code message}，便于在监控中心直接看到原因。
 * </p>
 */
@Service
public class InfrastructureMonitorServiceImpl implements InfrastructureMonitorService {

    /** 与业务服务、application.yml 保持一致的默认文件存储根目录 */
    private static final String DEFAULT_STORAGE_DIR = "E:/ai_knowledge-base/docker/data/files";

    private final JdbcTemplate jdbcTemplate;
    private final RedisConnectionFactory redisConnectionFactory;
    private final RestTemplate restTemplate;
    private final MonitorProperties props;

    public InfrastructureMonitorServiceImpl(JdbcTemplate jdbcTemplate,
                                            RedisConnectionFactory redisConnectionFactory,
                                            @Qualifier("monitorRestTemplate") RestTemplate restTemplate,
                                            MonitorProperties props) {
        this.jdbcTemplate = jdbcTemplate;
        this.redisConnectionFactory = redisConnectionFactory;
        this.restTemplate = restTemplate;
        this.props = props;
    }

    @Override
    public List<InfrastructureComponentVO> probeAll() {
        List<InfrastructureComponentVO> result = new ArrayList<>();
        result.add(probePostgresql());
        result.add(probeRedis());
        result.add(probeElasticsearch());
        result.add(probeRabbitmq());
        result.add(probeNacos());
        result.add(probeTei("tei-embedding", "TEI Embedding (bge-m3)", props.getTei().get("embedding")));
        result.add(probeTei("tei-reranker", "TEI Reranker (bge-reranker)", props.getTei().get("reranker")));
        result.add(probeLocalStorage());
        result.add(probeMilvus());
        return result;
    }

    private InfrastructureComponentVO probePostgresql() {
        var b = InfrastructureComponentVO.builder("postgresql", "PostgreSQL 业务主库",
                "database", props.getPostgresqlEndpoint());
        long start = System.nanoTime();
        try {
            Integer one = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            if (one != null && one == 1) {
                b.status("UP").metric("query", "SELECT 1 -> 1");
            } else {
                b.status("DEGRADED").message("返回异常值");
            }
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    private InfrastructureComponentVO probeRedis() {
        var b = InfrastructureComponentVO.builder("redis", "Redis 缓存",
                "cache", props.getRedisEndpoint());
        long start = System.nanoTime();
        try (RedisConnection conn = redisConnectionFactory.getConnection()) {
            String pong = conn.ping();
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            if ("PONG".equalsIgnoreCase(pong)) {
                b.status("UP").metric("ping", "PONG");
            } else {
                b.status("DEGRADED").metric("ping", pong);
            }
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    private InfrastructureComponentVO probeElasticsearch() {
        var b = InfrastructureComponentVO.builder("elasticsearch", "Elasticsearch 全文检索",
                "search", props.getElasticsearch().url());
        long start = System.nanoTime();
        try {
            Map<?, ?> health = restTemplate.getForObject(props.getElasticsearch().url() + "/_cluster/health",
                    LinkedHashMap.class);
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            if (health != null) {
                String status = String.valueOf(health.get("status"));
                b.metric("cluster_status", status);
                b.metric("number_of_nodes", health.get("number_of_nodes"));
                b.metric("number_of_data_nodes", health.get("number_of_data_nodes"));
                b.status(switch (status) {
                    case "green" -> "UP";
                    case "yellow" -> "DEGRADED";
                    default -> "DOWN";
                });
            } else {
                b.status("DOWN").message("空响应");
            }
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    private InfrastructureComponentVO probeRabbitmq() {
        MonitorProperties.Rabbitmq r = props.getRabbitmq();
        var b = InfrastructureComponentVO.builder("rabbitmq", "RabbitMQ 消息队列",
                "mq", r.getUrl());
        long start = System.nanoTime();
        try {
            org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
            headers.setBasicAuth(r.getUsername(), r.getPassword() == null ? "" : r.getPassword());
            org.springframework.http.HttpEntity<Void> entity = new org.springframework.http.HttpEntity<>(headers);
            org.springframework.http.ResponseEntity<LinkedHashMap> resp = restTemplate.exchange(
                    r.getUrl() + "/api/overview", org.springframework.http.HttpMethod.GET, entity, LinkedHashMap.class);
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            LinkedHashMap body = resp.getBody();
            if (body != null && resp.getStatusCode().is2xxSuccessful()) {
                Object qt = body.get("queue_totals");
                if (qt instanceof Map<?, ?> m) {
                    b.metric("messages", m.get("messages"));
                    b.metric("messages_ready", m.get("messages_ready"));
                    b.metric("messages_unacknowledged", m.get("messages_unacknowledged"));
                }
                b.metric("listeners", body.get("listeners") instanceof List<?> l ? l.size() : null);
                b.status("UP");
            } else {
                b.status("DOWN").message("HTTP " + resp.getStatusCode());
            }
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    private InfrastructureComponentVO probeNacos() {
        var b = InfrastructureComponentVO.builder("nacos", "Nacos 注册/配置中心",
                "registry", props.getNacos().url());
        long start = System.nanoTime();
        try {
            String body = restTemplate.getForObject(
                    props.getNacos().url() + "/nacos/v1/console/health/liveness", String.class);
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            b.status(body != null && (body.trim().equalsIgnoreCase("OK") || body.contains("UP")) ? "UP" : "DEGRADED")
                    .metric("liveness", body);
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    private InfrastructureComponentVO probeTei(String key, String name, String baseUrl) {
        var b = InfrastructureComponentVO.builder(key, name, "inference", baseUrl);
        if (baseUrl == null) { return b.status("DOWN").message("未配置地址").build(); }
        long start = System.nanoTime();
        try {
            LinkedHashMap info = restTemplate.getForObject(baseUrl + "/info", LinkedHashMap.class);
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            if (info != null) {
                b.metric("model", info.get("model_id"));
                b.metric("backend", info.get("backend"));
                b.status("UP");
            } else {
                b.status("DOWN").message("空响应");
            }
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    /**
     * 探活本地文件存储目录：自动创建、检查可写，并上报剩余空间。
     * 目录与业务服务保持一致（默认 {@code E:/ai_knowledge-base/docker/data/files}）。
     */
    private InfrastructureComponentVO probeLocalStorage() {
        String configured = props.getLocalStorageDir();
        Path dir = (configured == null || configured.isBlank()
                ? Paths.get(DEFAULT_STORAGE_DIR)
                : Paths.get(configured.trim())).toAbsolutePath().normalize();
        var b = InfrastructureComponentVO.builder("local-storage", "本地文件存储",
                "object-storage", dir.toString());
        long start = System.nanoTime();
        try {
            Files.createDirectories(dir);
            if (!Files.isDirectory(dir) || !Files.isWritable(dir)) {
                throw new IllegalStateException("目录不可写");
            }
            b.latencyMs((System.nanoTime() - start) / 1_000_000)
                    .status("UP")
                    .metric("usable-space-gb", dir.toFile().getUsableSpace() / (1024 * 1024 * 1024));
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }

    /** 探活 Milvus 向量库（本地磁盘存储模式）的 /healthz。 */
    private InfrastructureComponentVO probeMilvus() {
        String baseUrl = "http://" + props.getMilvus().getHost() + ":" + props.getMilvus().getMetricsPort();
        var b = InfrastructureComponentVO.builder("milvus", "Milvus 向量库（本地存储）", "vector", baseUrl);
        long start = System.nanoTime();
        try {
            org.springframework.http.ResponseEntity<Void> resp = restTemplate.exchange(
                    baseUrl + "/healthz", org.springframework.http.HttpMethod.GET, null, Void.class);
            b.latencyMs((System.nanoTime() - start) / 1_000_000);
            b.status(resp.getStatusCode().is2xxSuccessful() ? "UP" : "DOWN")
                    .metric("health", resp.getStatusCode().value());
        } catch (Exception e) {
            b.status("DOWN").latencyMs((System.nanoTime() - start) / 1_000_000).message(e.getMessage());
        }
        return b.build();
    }
}
