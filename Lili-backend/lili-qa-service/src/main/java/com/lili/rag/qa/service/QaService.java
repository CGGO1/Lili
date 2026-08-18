package com.lili.rag.qa.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.chat.service.ChatModelService;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.api.group.GroupAccessGateway;
import com.lili.rag.metrics.LlmEndpoint;
import com.lili.rag.metrics.LlmModule;
import com.lili.rag.metrics.collector.LlmUsageCollector;
import com.lili.rag.metrics.cost.LlmCostCalculator;
import com.lili.rag.metrics.model.dto.LlmUsageRecordDTO;
import com.lili.rag.qa.model.EvidenceLevel;
import com.lili.rag.qa.model.dto.AskQuestionRequest;
import com.lili.rag.qa.model.entity.QaSessionEntity;
import com.lili.rag.qa.model.vo.AskQuestionResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.ai.document.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 知识问答入口服务。
 * <p>
 * 负责协调权限校验和问答流程：
 * 先校验用户对目标群组的读取权限，再委托 {@link QaChatService} 执行实际的检索和回答生成，
 * 并在调用完成后记录 LLM 用量。
 * </p>
 * <p>
 * 每次提问都会归属到一个 QA 会话（{@link QaSessionEntity}）：
 * 客户端传入 {@code sessionId} 时复用已有会话，否则自动创建新会话，
 * 从而实现"多轮连续追问落在同一会话、不在侧边栏无限新增条目"的体验（与 AI 助手一致）。
 * </p>
 */
@Service
public class QaService {

    private static final Logger log = LoggerFactory.getLogger(QaService.class);
    private static final String INSUFFICIENT_EVIDENCE_CODE = "INSUFFICIENT_EVIDENCE";
    private static final String SYSTEM_ERROR_CODE = "SYSTEM_ERROR";

    private final GroupAccessGateway groupAccessGateway;
    private final QaChatService qaChatService;
    private final CurrentUserService currentUserService;
    private final ChatModelService chatModelService;
    private final ChatMediaService chatMediaService;
    private final LlmUsageCollector llmUsageCollector;
    private final LlmCostCalculator llmCostCalculator;
    private final QaRecordPersistenceService qaRecordPersistenceService;
    private final QaSessionService qaSessionService;

    /**
     * 构造函数。
     *
     * @param groupAccessGateway 群组成员关系服务，用于校验用户权限
     * @param qaChatService          问答对话服务，执行实际的检索和大模型问答
     * @param currentUserService     当前用户服务，用于获取当前登录用户
     * @param llmUsageCollector      LLM 用量采集器
     * @param llmCostCalculator      LLM 费用计算器
     * @param qaRecordPersistenceService QA 记录持久化服务
     * @param qaSessionService       QA 会话服务，用于解析/创建会话并维护会话元数据
     */
    public QaService(
            GroupAccessGateway groupAccessGateway,
            QaChatService qaChatService,
            CurrentUserService currentUserService,
            ChatModelService chatModelService,
            ChatMediaService chatMediaService,
            LlmUsageCollector llmUsageCollector,
            LlmCostCalculator llmCostCalculator,
            QaRecordPersistenceService qaRecordPersistenceService,
            QaSessionService qaSessionService) {
        this.groupAccessGateway = groupAccessGateway;
        this.qaChatService = qaChatService;
        this.currentUserService = currentUserService;
        this.chatModelService = chatModelService;
        this.chatMediaService = chatMediaService;
        this.llmUsageCollector = llmUsageCollector;
        this.llmCostCalculator = llmCostCalculator;
        this.qaRecordPersistenceService = qaRecordPersistenceService;
        this.qaSessionService = qaSessionService;
    }

    /**
     * 处理用户提问请求。
     * <p>
     * 1. 校验当前用户对目标群组的读取权限（非成员将抛出异常）。<br>
     * 2. 解析或创建 QA 会话（传入 sessionId 则复用，否则新建）。<br>
     * 3. 委托 {@link QaChatService} 执行检索和回答生成。<br>
     * 4. 将问答记录写入会话，并刷新会话的最后消息时间与标题。<br>
     * 5. 记录 LLM 用量。
     * </p>
     *
     * @param request            HTTP 请求对象，用于提取用户身份
     * @param askQuestionRequest 问答请求 DTO
     * @return 问答响应（含会话 ID）
     */
    public AskQuestionResponse ask(HttpServletRequest request, AskQuestionRequest askQuestionRequest) {
        Long groupId = askQuestionRequest.getGroupId();
        groupAccessGateway.requireGroupReadable(groupId);
        Long userId = currentUserService.getRequiredCurrentUser().userId();

        String model = resolveQaModel(askQuestionRequest);

        QaSessionEntity session = qaSessionService.resolveSessionForAsk(userId, askQuestionRequest);
        Long sessionId = session.getId();

        QaChatService.AskResult result = qaChatService.askWithUsage(
                groupId, askQuestionRequest.getQuestion(), model, resolveQaMedia(askQuestionRequest));

        Long recordId = saveQaRecord(
                userId,
                groupId,
                sessionId,
                askQuestionRequest.getQuestion(),
                LlmEndpoint.QA_ASK,
                result.response(),
                result.evidenceLevel(),
                result.usage(),
                result.documents(),
                true,
                null,
                model
        );
        recordUsage(userId, groupId, LlmEndpoint.QA_ASK, result.usage(), true, null, model);

        qaSessionService.touchLastMessageAt(sessionId, userId);
        qaSessionService.autoRenameSessionIfNeeded(userId, sessionId, askQuestionRequest.getQuestion());

        return result.response().withRecordId(recordId).withSessionId(sessionId);
    }

    /** 统一保存同步和流式 QA 记录，隐藏持久化服务的命令对象组装细节。 */
    private Long saveQaRecord(Long userId, Long groupId, Long sessionId, String question, String endpoint,
                              AskQuestionResponse response,
                              com.lili.rag.qa.model.EvidenceLevel evidenceLevel,
                              QaChatService.UsageInfo usage,
                              List<Document> documents,
                              boolean success,
                              String errorMessage,
                              String model) {
        return qaRecordPersistenceService.saveCompleted(new QaRecordPersistenceService.SaveCommand(
                sessionId,
                userId,
                groupId,
                question,
                endpoint,
                model != null ? model : chatModelService.getDefaultModel(),
                response,
                evidenceLevel,
                usage,
                documents == null ? List.of() : documents,
                success,
                errorMessage
        ));
    }

    /**
     * 处理流式用户提问请求。
     * <p>
     * 1. 校验当前用户对目标群组的读取权限（非成员将抛出异常）。<br>
     * 2. 先解析或创建 QA 会话，确保流式回答落在该会话下。<br>
     * 3. 委托 {@link QaChatService#askStream(Long, String, java.util.function.Consumer)} 执行流式检索和回答生成。<br>
     * 4. 在流完成后记录 LLM 用量，并刷新会话元数据。
     * </p>
     * <p>
     * 返回的 {@link QaChatService.StreamContext} 包含：<br>
     * {@code tokenStream} — 大模型逐 token 输出的文本流；<br>
     * {@code documents} — 检索到的证据文档，供 SSE 调用方在流结束后组装引用来源。
     * </p>
     *
     * @param request            HTTP 请求对象，用于提取用户身份
     * @param askQuestionRequest 问答请求 DTO
     * @return 流式问答上下文
     */
    public QaChatService.StreamContext askStream(HttpServletRequest request, AskQuestionRequest askQuestionRequest) {
        Long groupId = askQuestionRequest.getGroupId();
        groupAccessGateway.requireGroupReadable(groupId);
        Long userId = currentUserService.getRequiredCurrentUser().userId();

        String model = resolveQaModel(askQuestionRequest);

        // 先解析/创建会话，确保后续流式回答记录归属到正确的会话。
        QaSessionEntity session = qaSessionService.resolveSessionForAsk(userId, askQuestionRequest);
        Long sessionId = session.getId();

        AtomicReference<QaChatService.UsageInfo> usageRef = new AtomicReference<>(
                new QaChatService.UsageInfo(0, 0, 0, false, 0L));
        QaChatService.StreamContext rawContext = qaChatService.askStream(
                groupId,
                askQuestionRequest.getQuestion(),
                usage -> {
                        usageRef.set(usage);
                        recordUsage(userId, groupId, LlmEndpoint.QA_STREAM_ASK, usage, true, null, model);
                },
                model,
                resolveQaMedia(askQuestionRequest));
        StringBuilder answerBuilder = new StringBuilder();
        AtomicReference<Long> recordIdRef = new AtomicReference<>();
        // 包装原始 token 流：边推送边收集完整回答，结束后再落 QA 记录。
        Flux<String> persistedTokenStream = rawContext.tokenStream()
                .doOnNext(answerBuilder::append)
                .doOnComplete(() -> {
                    AskQuestionResponse response = AskQuestionResponse.answered(
                            answerBuilder.toString(),
                            List.of());
                    Long recordId = saveQaRecord(
                            userId,
                            groupId,
                            sessionId,
                            askQuestionRequest.getQuestion(),
                            LlmEndpoint.QA_STREAM_ASK,
                            response,
                            rawContext.evidenceLevel(),
                            usageRef.get(),
                            rawContext.documents(),
                            true,
                            null,
                            model
                    );
                    recordIdRef.set(recordId);
                    qaSessionService.touchLastMessageAt(sessionId, userId);
                    qaSessionService.autoRenameSessionIfNeeded(userId, sessionId, askQuestionRequest.getQuestion());
                })
                .doOnError(error -> {
                    // 无证据属于业务拒答，其它异常记录为系统失败。
                    boolean insufficientEvidence = error instanceof BusinessException
                            && error.getMessage() != null
                            && error.getMessage().startsWith(INSUFFICIENT_EVIDENCE_CODE);
                    String message = error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();
                    AskQuestionResponse response = insufficientEvidence
                            ? AskQuestionResponse.unanswered(INSUFFICIENT_EVIDENCE_CODE, message, List.of())
                            : AskQuestionResponse.unanswered(SYSTEM_ERROR_CODE, message, List.of());
                    Long recordId = saveQaRecord(
                            userId,
                            groupId,
                            sessionId,
                            askQuestionRequest.getQuestion(),
                            LlmEndpoint.QA_STREAM_ASK,
                            response,
                            insufficientEvidence ? EvidenceLevel.NONE : rawContext.evidenceLevel(),
                            usageRef.get(),
                            rawContext.documents(),
                            insufficientEvidence,
                            insufficientEvidence ? null : message,
                            model
                    );
                    recordIdRef.set(recordId);
                    qaSessionService.touchLastMessageAt(sessionId, userId);
                    qaSessionService.autoRenameSessionIfNeeded(userId, sessionId, askQuestionRequest.getQuestion());
                });
        return new QaChatService.StreamContext(
                persistedTokenStream,
                rawContext.documents(),
                rawContext.evidenceLevel(),
                recordIdRef);
    }

    /**
     * 解析 QA 使用的模型 ID。
     * <p>携带图片时强制切换到视觉模型（不经白名单校验），否则使用用户指定或默认模型。</p>
     */
    private String resolveQaModel(AskQuestionRequest request) {
        if (!resolveQaMedia(request).isEmpty()) {
            return chatModelService.resolveVisionModel();
        }
        return chatModelService.resolveModel(request.getModel());
    }

    /** resolve request media; prefers {@code media}, falls back to legacy imageUrls */
    private List<ChatMedia> resolveQaMedia(AskQuestionRequest request) {
        List<ChatMedia> media = request.getMedia();
        if (media != null && !media.isEmpty()) {
            return chatMediaService.validateSingleKind(media);
        }
        if (request.getImageUrls() == null || request.getImageUrls().isEmpty()) {
            return List.of();
        }
        return request.getImageUrls().stream()
                .filter(u -> u != null && !u.isBlank())
                .map(u -> ChatMedia.image(u.trim()))
                .toList();
    }

    private void recordUsage(Long userId, Long groupId, String endpoint,
                             QaChatService.UsageInfo usage, boolean success, String errorMessage,
                             String model) {
        String resolvedModel = model != null ? model : chatModelService.getDefaultModel();
        try {
            BigDecimal cost = llmCostCalculator.calculate(resolvedModel, usage.promptTokens(), usage.completionTokens());
            LlmUsageRecordDTO dto = LlmUsageRecordDTO.builder()
                    .userId(userId)
                    .groupId(groupId)
                    .module(LlmModule.QA)
                    .endpoint(endpoint)
                    .promptTokens(usage.promptTokens())
                    .completionTokens(usage.completionTokens())
                    .totalTokens(usage.totalTokens())
                    .isEstimated(usage.estimated())
                    .costAmount(cost)
                    .latencyMs(usage.latencyMs())
                    .success(success)
                    .errorMessage(errorMessage)
                    .modelName(resolvedModel)
                    .build();
            llmUsageCollector.record(dto);
        } catch (Exception e) {
            log.warn("QA用量记录失败: userId={}, groupId={}, endpoint={}", userId, groupId, endpoint, e);
        }
    }
}
