package com.lili.rag.graph.neo4j;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 基于 Neo4j HTTP 事务 API 的轻量客户端（无需官方 Java Driver，避免额外依赖）。
 * <p>
 * 通过 {@code POST /db/{database}/tx/commit} 执行 Cypher 语句。
 * 单条语句模式足够图谱的增删查场景；复杂事务可后续扩展为多语句事务。
 * </p>
 */
@Component
public class Neo4jRestClient {

    private final RestTemplate restTemplate;
    private final Neo4jProperties props;

    public Neo4jRestClient(RestTemplate restTemplate, Neo4jProperties props) {
        this.restTemplate = restTemplate;
        this.props = props;
    }

    /** 执行一条 Cypher，返回结果行（每行是一个 List<Object>，与 columns 顺序对应）。 */
    public List<List<Object>> execute(String cypher, Map<String, Object> parameters) {
        String url = props.getUri().replaceAll("/$", "")
                + "/db/" + props.getDatabase() + "/tx/commit";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBasicAuth(props.getUsername(), props.getPassword());

        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> stmt = new LinkedHashMap<>();
        stmt.put("statement", cypher);
        stmt.put("parameters", parameters == null ? Map.of() : parameters);
        body.put("statements", List.of(stmt));

        HttpEntity<Map<String, Object>> entity = new HttpEntity<>(body, headers);
        CommitResponse resp = restTemplate.postForObject(url, entity, CommitResponse.class);
        if (resp == null || resp.results == null) {
            return List.of();
        }
        List<List<Object>> rows = new ArrayList<>();
        for (CommitResponse.Result r : resp.results) {
            if (r.data == null) continue;
            for (CommitResponse.Row row : r.data) {
                rows.add(row.row == null ? List.of() : row.row);
            }
        }
        // 若 Neo4j 返回错误，抛出便于上层捕获
        if (resp.errors != null) {
            for (CommitResponse.Error e : resp.errors) {
                if (e.message != null && !e.message.isBlank()) {
                    throw new Neo4jException(e.message + (e.code != null ? " (" + e.code + ")" : ""));
                }
            }
        }
        return rows;
    }

    /** 仅执行（写入/删除类），不关心返回数据。 */
    public void executeVoid(String cypher, Map<String, Object> parameters) {
        execute(cypher, parameters);
    }

    public static class Neo4jException extends RuntimeException {
        public Neo4jException(String message) { super(message); }
    }

    // ── HTTP 响应反序列化结构 ──
    @JsonIgnoreProperties(ignoreUnknown = true)
    static class CommitResponse {
        public List<Result> results;
        public List<Error> errors;

        @JsonIgnoreProperties(ignoreUnknown = true)
        static class Result {
            public List<String> columns;
            public List<Row> data;
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        static class Row {
            public List<Object> row;
            @JsonProperty("meta")
            public List<Object> meta;
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        static class Error {
            public String code;
            public String message;
        }
    }
}
