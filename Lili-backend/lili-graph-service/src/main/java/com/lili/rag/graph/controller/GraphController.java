package com.lili.rag.graph.controller;

import com.lili.rag.api.mq.DocumentReadyMessage;
import com.lili.rag.api.mq.LiliMqTopology;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.log.OperationLog;
import com.lili.rag.graph.model.*;
import com.lili.rag.graph.service.GraphService;
import jakarta.validation.Valid;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 知识图谱对外接口（仅管理员）。前端图谱页与抽取工具调用。
 */
@RestController
@RequestMapping("/api/graph")
@OperationLog
public class GraphController {

    private final CurrentUserService currentUserService;
    private final GraphService graphService;
    private final RabbitTemplate rabbitTemplate;

    public GraphController(CurrentUserService currentUserService, GraphService graphService,
                           @Qualifier("ingestionRabbitTemplate") RabbitTemplate rabbitTemplate) {
        this.currentUserService = currentUserService;
        this.graphService = graphService;
        this.rabbitTemplate = rabbitTemplate;
    }

    @PostMapping("/entities")
    public ApiResponse<Void> upsertEntities(@Valid @RequestBody List<EntityNode> entities) {
        currentUserService.requireSystemAdmin();
        graphService.upsertEntities(entities);
        return ApiResponse.success(null);
    }

    @PostMapping("/relations")
    public ApiResponse<Void> upsertRelations(@Valid @RequestBody List<Relation> relations) {
        currentUserService.requireSystemAdmin();
        graphService.upsertRelations(relations);
        return ApiResponse.success(null);
    }

    @GetMapping("/query")
    public ApiResponse<GraphData> query(@RequestParam String groupId,
                                        @RequestParam(defaultValue = "200") int limit) {
        currentUserService.requireBusinessUser();
        return ApiResponse.success(graphService.query(groupId, limit));
    }

    @GetMapping("/stats")
    public ApiResponse<GraphStats> stats(@RequestParam String groupId) {
        currentUserService.requireBusinessUser();
        return ApiResponse.success(graphService.stats(groupId));
    }

    @GetMapping("/groups")
    public ApiResponse<List<GroupInfo>> groups() {
        currentUserService.requireBusinessUser();
        return ApiResponse.success(graphService.groups());
    }

    @PostMapping("/extract-document")
    public ApiResponse<GraphData> extractDocument(@RequestBody DocumentGraphRequest request) {
        currentUserService.requireBusinessUser();
        return ApiResponse.success(graphService.extractDocument(request.docId(), request.groupId()));
    }

    @GetMapping("/document")
    public ApiResponse<GraphData> documentGraph(@RequestParam Long groupId, @RequestParam Long docId) {
        currentUserService.requireBusinessUser();
        return ApiResponse.success(graphService.documentGraph(groupId, docId));
    }

    @GetMapping("/documents")
    public ApiResponse<List<DocGraphInfo>> documents(@RequestParam Long groupId) {
        currentUserService.requireBusinessUser();
        return ApiResponse.success(graphService.listDocuments(groupId));
    }

    /**
     * 异步触发某文档图谱生成：仅投递 MQ 事件，由 GraphDocumentReadyConsumer 异步跑 LLM 抽取，
     * 避免前端同步等待（大模型抽取耗时可达分钟级）。前端轮询 /document 即可获取结果。
     */
    @PostMapping("/generate")
    public ApiResponse<Void> triggerGeneration(@RequestBody DocumentGraphRequest request) {
        currentUserService.requireBusinessUser();
        rabbitTemplate.convertAndSend(
                LiliMqTopology.DOCUMENT_READY_EXCHANGE,
                LiliMqTopology.DOCUMENT_READY_ROUTING_KEY,
                new DocumentReadyMessage(request.docId(), request.groupId()));
        return ApiResponse.success(null);
    }

    @PostMapping("/extract")
    public ApiResponse<GraphData> extract(@Valid @RequestBody ExtractRequest request) {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(graphService.extractAndBuild(request));
    }

    @DeleteMapping("/clear")
    public ApiResponse<Void> clear(@RequestParam String groupId) {
        currentUserService.requireSystemAdmin();
        graphService.clear(groupId);
        return ApiResponse.success(null);
    }
}
