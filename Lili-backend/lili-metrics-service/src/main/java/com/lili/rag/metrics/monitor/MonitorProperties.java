package com.lili.rag.metrics.monitor;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 监控中心依赖的中间件连接信息。
 * <p>
 * 兜底值取自 {@code application.yml}，生产环境由 Nacos 同名键覆盖。
 * 所有地址默认走 {@code localhost:<映射端口>}，因为后端微服务是在宿主机
 * 以 {@code --spring.profiles.active=docker} 运行，而非 docker 网络内部。
 * </p>
 */
@Configuration
@ConfigurationProperties(prefix = "lili.rag.monitor")
public class MonitorProperties {

    private String postgresqlEndpoint = "localhost:5432";
    private String redisEndpoint = "localhost:6379";
    private Endpoint elasticsearch = new Endpoint("http://localhost:9200");
    private Rabbitmq rabbitmq = new Rabbitmq();
    private Endpoint nacos = new Endpoint("http://localhost:8848");
    private Map<String, String> tei = defaultMap("embedding", "http://localhost:8081",
            "reranker", "http://localhost:8082");
    /** 本地文件存储根目录，留空则用 E:/ai_knowledge-base/docker/data/files（需与业务服务一致） */
    private String localStorageDir = "";
    private Milvus milvus = new Milvus();

    public record Endpoint(String url) {}

    public static class Rabbitmq {
        private String url = "http://localhost:15672";
        private String username = "lili";
        private String password = "";
        public String getUrl() { return url; }
        public void setUrl(String url) { this.url = url; }
        public String getUsername() { return username; }
        public void setUsername(String username) { this.username = username; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
    }

    public static class Milvus {
        private String host = "localhost";
        private int port = 19530;
        /** /healthz 探活端口（metrics 端口），与 gRPC 的 19530 不同 */
        private int metricsPort = 9091;
        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public int getMetricsPort() { return metricsPort; }
        public void setMetricsPort(int v) { this.metricsPort = v; }
    }

    private static Map<String, String> defaultMap(String k1, String v1, String k2, String v2) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(k1, v1);
        m.put(k2, v2);
        return m;
    }

    public String getPostgresqlEndpoint() { return postgresqlEndpoint; }
    public void setPostgresqlEndpoint(String v) { this.postgresqlEndpoint = v; }
    public String getRedisEndpoint() { return redisEndpoint; }
    public void setRedisEndpoint(String v) { this.redisEndpoint = v; }
    public Endpoint getElasticsearch() { return elasticsearch; }
    public void setElasticsearch(Endpoint v) { this.elasticsearch = v; }
    public Rabbitmq getRabbitmq() { return rabbitmq; }
    public void setRabbitmq(Rabbitmq v) { this.rabbitmq = v; }
    public Endpoint getNacos() { return nacos; }
    public void setNacos(Endpoint v) { this.nacos = v; }
    public Map<String, String> getTei() { return tei; }
    public void setTei(Map<String, String> v) { this.tei = v; }
    public String getLocalStorageDir() { return localStorageDir; }
    public void setLocalStorageDir(String v) { this.localStorageDir = v; }
    public Milvus getMilvus() { return milvus; }
    public void setMilvus(Milvus v) { this.milvus = v; }
}
