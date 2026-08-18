package com.lili.rag.graph.neo4j;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Neo4j 连接信息（HTTP 事务 API）。
 */
@Configuration
@ConfigurationProperties(prefix = "lili.rag.neo4j")
public class Neo4jProperties {
    private String uri = "http://localhost:7474";
    private String username = "neo4j";
    private String password = "lilineo4j";
    private String database = "neo4j";

    public String getUri() { return uri; }
    public void setUri(String uri) { this.uri = uri; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public String getDatabase() { return database; }
    public void setDatabase(String database) { this.database = database; }
}
