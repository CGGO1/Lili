package com.lili.rag.assistant.service;

import com.lili.rag.assistant.agent.AssistantAgentFacade;
import com.lili.rag.assistant.model.dto.chat.AssistantChatRequest;
import com.lili.rag.assistant.model.dto.message.AssistantMessageCreateDTO;
import com.lili.rag.assistant.model.enums.AssistantToolMode;
import com.lili.rag.assistant.model.vo.chat.AssistantAgentResult;
import com.lili.rag.assistant.model.vo.chat.AssistantChatResponse;
import com.lili.rag.assistant.model.vo.chat.AssistantChatStreamEvent;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.assistant.support.UnsupportedCapabilityGuard;
import org.springframework.ai.chat.messages.UserMessage;
import com.lili.rag.assistant.model.vo.message.AssistantMessageVO;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.chat.service.ChatModelService;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.api.group.GroupAccessGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.lili.rag.metrics.LlmEndpoint;
import com.lili.rag.metrics.LlmModule;
import com.lili.rag.metrics.collector.LlmUsageCollector;
import com.lili.rag.metrics.cost.LlmCostCalculator;
import com.lili.rag.metrics.model.dto.LlmUsageRecordDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Consumer;

/**
 * 助手核心服务。
 * <p>编排聊天流程，包括消息验证、用户消息持久化、Agent 调用、助手回复持久化等。</p>
 * <p>提供同步聊天和流式聊天两种模式，两种模式共享相同的业务流程编排。</p>
 */
@Service
public class AssistantService {

    private final AssistantConversationService assistantConversationService;
    private final AssistantAgentFacade assistantAgentFacade;
    private final GroupAccessGateway groupAccessGateway;
    private final CurrentUserService currentUserService;
    private final ObjectMapper objectMapper;
    private final LlmUsageCollector llmUsageCollector;
    private final LlmCostCalculator llmCostCalculator;
    private final ChatModelService chatModelService;
    private final ChatMediaService chatMediaService;
    private final UnsupportedCapabilityGuard capabilityGuard;

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    private static final int TOKEN_ESTIMATE_DIVISOR = 4;

    public AssistantService(
            AssistantConversationService assistantConversationService,
            AssistantAgentFacade assistantAgentFacade,
            GroupAccessGateway groupAccessGateway,
            CurrentUserService currentUserService,
            ObjectMapper objectMapper,
            LlmUsageCollector llmUsageCollector,
            LlmCostCalculator llmCostCalculator,
            ChatModelService chatModelService,
            ChatMediaService chatMediaService,
            UnsupportedCapabilityGuard capabilityGuard
    ) {
        this.assistantConversationService = assistantConversationService;
        this.assistantAgentFacade = assistantAgentFacade;
        this.groupAccessGateway = groupAccessGateway;
        this.currentUserService = currentUserService;
        this.objectMapper = objectMapper;
        this.llmUsageCollector = llmUsageCollector;
        this.llmCostCalculator = llmCostCalculator;
        this.chatModelService = chatModelService;
        this.chatMediaService = chatMediaService;
        this.capabilityGuard = capabilityGuard;
    }

    /**
     * 同步聊天入口。
     * <p>按顺序执行：参数校验 → 保存用户消息 → 调用 Agent → 保存助手回复 → 返回完整响应。</p>
     *
     * @param chatRequest 聊天请求体，包含会话ID、消息内容、工具模式等
     * @return 聊天响应，包含助手回复内容和引用来源
     * @throws BusinessException 如果请求参数校验失败
     */
    @Transactional
    public AssistantChatResponse chat(AssistantChatRequest chatRequest) {
        long startTime = System.currentTimeMillis();
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        AssistantChatRequest safeRequest = requireChatRequest(chatRequest);
        // 前端可自选模型；未传或传空时回落到 lili.chat.default-model，非法模型直接抛业务异常。
        // 携带图片时强制走视觉模型（普通文本模型无法读取图片）。
        List<ChatMedia> media = resolveMedia(safeRequest);
        boolean hasMedia = !media.isEmpty();
        String model = hasMedia
                ? chatModelService.resolveVisionModel()
                : chatModelService.resolveModel(safeRequest.model());
        UserMessage userMessage = chatMediaService.buildUserMessage(safeRequest.message(), media);

        String reply = null;
        boolean success = false;
        String errorMessage = null;
        try {
            // 仅对话模式先落用户消息，再调模型，这样后续 hook 可以基于最新会话状态重建上下文。
            saveUserMessage(currentUser.userId(), safeRequest);
            if (capabilityGuard.isUnsupportedRequest(safeRequest.message())) {
                String canned = UnsupportedCapabilityGuard.DEFAULT_REPLY;
                AssistantExecutionResult executionResult = new AssistantExecutionResult(canned, null, List.of());
                AssistantMessageVO assistantMessage = saveAssistantMessage(
                        currentUser.userId(), safeRequest, executionResult);
                success = true;
                reply = canned;
                return new AssistantChatResponse(
                        safeRequest.sessionId(),
                        assistantMessage.messageId(),
                        canned,
                        safeRequest.toolMode(),
                        safeRequest.groupId(),
                        List.of()
                );
            }
            AssistantExecutionResult executionResult = executeAssistant(
                    currentUser.userId(),
                    safeRequest,
                    model,
                    userMessage
            );
            reply = executionResult.reply();
            AssistantMessageVO assistantMessage = saveAssistantMessage(
                    currentUser.userId(),
                    safeRequest,
                    executionResult
            );
            success = true;
            return new AssistantChatResponse(
                    safeRequest.sessionId(),
                    assistantMessage.messageId(),
                    assistantMessage.content(),
                    safeRequest.toolMode(),
                    safeRequest.groupId(),
                    executionResult.citations()
            );
        } catch (Exception e) {
            errorMessage = e.getMessage();
            throw e;
        } finally {
            recordUsage(
                    currentUser.userId(),
                    safeRequest.groupId(),
                    safeRequest.sessionId(),
                    LlmEndpoint.ASSISTANT_CHAT,
                    safeRequest.message(),
                    reply,
                    startTime,
                    success,
                    errorMessage,
                    model
            );
        }
    }

    /**
     * 流式聊天入口（简化版本）。
     * <p>使用默认的 Agent 流式执行逻辑，将模型输出的 delta 逐段通过 eventEmitter 推送给前端。</p>
     *
     * <p>注意：本方法在 SSE 工作线程中执行，身份认证依赖调用方（Controller）在工作线程里
     * 通过 {@code UserContext} 重建的已认证用户，不再依赖（也不接收）{@code HttpServletRequest}，
     * 以避免请求对象在控制器返回后被容器回收导致的跨线程访问问题。</p>
     *
     * @param chatRequest    聊天请求体
     * @param eventEmitter   流式事件发射器，用于推送 SSE 事件
     */
    @Transactional
    public void streamChat(
            AssistantChatRequest chatRequest,
            AssistantStreamEventEmitter eventEmitter
    ) {
        if (chatRequest == null) {
            throw new BusinessException("聊天请求不能为空");
        }
        // 携带图片时强制走视觉模型，否则按前端选择/默认模型解析（非法模型提前失败）。
        List<ChatMedia> media = resolveMedia(chatRequest);
        boolean hasMedia = !media.isEmpty();
        String model = hasMedia
                ? chatModelService.resolveVisionModel()
                : chatModelService.resolveModel(chatRequest.model());
        // 构建带媒体的用户消息；流式执行器内部会把它交给 Agent。
        UserMessage userMessage = chatMediaService.buildUserMessage(chatRequest.message(), media);
        streamChat(chatRequest, eventEmitter, deltaEmitter ->
                assistantAgentFacade.streamChat(
                        currentUserService.requireBusinessUser().userId(),
                        chatRequest.sessionId(),
                        chatRequest.toolMode(),
                        chatRequest.groupId(),
                        userMessage,
                        model,
                        deltaEmitter
                ));
    }

    /**
     * 流式聊天入口（完整版本）。
     * <p>按顺序执行：参数校验 → 保存用户消息 → 发送 start 事件 → 执行 Agent 流式调用 →
     * 流式过程中逐段发送 delta 事件 → 保存助手回复 → 发送 done 事件。</p>
     *
     * @param chatRequest    聊天请求体
     * @param eventEmitter   流式事件发射器
     * @param streamExecutor 流式执行器，定义具体的 Agent 流式调用逻辑
     */
    @Transactional
    public void streamChat(
            AssistantChatRequest chatRequest,
            AssistantStreamEventEmitter eventEmitter,
            ChatStreamExecutor streamExecutor
    ) {
        long startTime = System.currentTimeMillis();
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        AssistantChatRequest safeRequest = requireChatRequest(chatRequest);
        // 流式场景和同步场景共享同一条主链，只是把模型回复拆成 delta 逐步回传给前端。
        // 用户消息是先落库，再调模型。
        // 实际调用模型的动作在 streamExecutor 里完成，这里解析出来只用于用量/成本记账。
        List<ChatMedia> media = resolveMedia(safeRequest);
        boolean hasMedia = !media.isEmpty();
        String model = hasMedia
                ? chatModelService.resolveVisionModel()
                : chatModelService.resolveModel(safeRequest.model());

        String reply = null;
        boolean success = false;
        String errorMessage = null;
        try {
            saveUserMessage(currentUser.userId(), safeRequest);

            // 告诉前端：流式回答开始了
            eventEmitter.emit(AssistantChatStreamEvent.start(
                    safeRequest.sessionId(),
                    safeRequest.toolMode(),
                    safeRequest.groupId()
            ));

            // 模型不支持的能力（生成图片/视频/音频等）：直接返回固定话术，不调用模型
            if (capabilityGuard.isUnsupportedRequest(safeRequest.message())) {
                AssistantExecutionResult executionResult = new AssistantExecutionResult(
                        UnsupportedCapabilityGuard.DEFAULT_REPLY, null, List.of());
                reply = executionResult.reply();
                AssistantMessageVO assistantMessage = saveAssistantMessage(
                        currentUser.userId(), safeRequest, executionResult);
                eventEmitter.emit(AssistantChatStreamEvent.delta(
                        safeRequest.sessionId(), safeRequest.toolMode(), safeRequest.groupId(), reply));
                eventEmitter.emit(AssistantChatStreamEvent.done(
                        safeRequest.sessionId(), safeRequest.toolMode(), safeRequest.groupId(),
                        assistantMessage.messageId(), reply, executionResult.citations()));
                success = true;
                return;
            }

            AssistantExecutionResult executionResult = executeAssistantStreaming(
                    currentUser.userId(),
                    safeRequest,
                    // 每当模型吐出一小段文本 delta, 包装为AssistantChatStreamEvent.delta()，再通过 eventEmitter.emit(...) 发给前端
                    delta -> eventEmitter.emit(AssistantChatStreamEvent.delta(
                            safeRequest.sessionId(),
                            safeRequest.toolMode(),
                            safeRequest.groupId(),
                            delta
                    )),
                    streamExecutor
            );
            reply = executionResult.reply();
            // 保存助手回复
            AssistantMessageVO assistantMessage = saveAssistantMessage(
                    currentUser.userId(),
                    safeRequest,
                    executionResult
            );

            // 发送done事件，表示流式回答结束
            eventEmitter.emit(AssistantChatStreamEvent.done(
                    safeRequest.sessionId(),
                    safeRequest.toolMode(),
                    safeRequest.groupId(),
                    assistantMessage.messageId(),
                    executionResult.reply(),
                    executionResult.citations()
            ));
            success = true;
        } catch (Exception e) {
            errorMessage = e.getMessage();
            throw e;
        } finally {
            recordUsage(
                    currentUser.userId(),
                    safeRequest.groupId(),
                    safeRequest.sessionId(),
                    LlmEndpoint.ASSISTANT_CHAT_STREAM,
                    safeRequest.message(),
                    reply,
                    startTime,
                    success,
                    errorMessage,
                    model
            );
        }
    }

    /**
     * 校验聊天请求参数的合法性。
     * <p>检查请求是否为 {@code null}，并根据工具模式校验 {@code groupId} 的传递规则：
     * {@code CHAT} 模式不允许传 {@code groupId}，{@code KB_SEARCH} 模式必须传 {@code groupId}。</p>
     *
     * @param chatRequest 聊天请求体
     * @return 校验通过后的聊天请求体
     * @throws BusinessException 如果参数校验失败
     */
    private AssistantChatRequest requireChatRequest(AssistantChatRequest chatRequest) {
        if (chatRequest == null) {
            throw new BusinessException("聊天请求不能为空");
        }
        if (chatRequest.toolMode() == AssistantToolMode.CHAT && chatRequest.groupId() != null) {
            throw new BusinessException("CHAT 模式不允许传 groupId");
        }
        if (chatRequest.toolMode() == AssistantToolMode.KB_SEARCH && chatRequest.groupId() == null) {
            throw new BusinessException("KB_SEARCH 模式必须传 groupId");
        }
        return chatRequest;
    }

    /**
     * 执行同步 Agent 调用。
     * <p>根据工具模式判断是否需要校验知识库可读权限，然后调用 {@link AssistantAgentFacade#chat}
     * 获取 Agent 回复结果，封装为 {@link AssistantExecutionResult}。</p>
     *
     * @param request    HTTP 请求对象，用于权限校验
     * @param userId     当前用户ID
     * @param safeRequest 已校验的聊天请求体
     * @param model       本次对话使用的模型 ID（已通过白名单解析）
     * @return Agent 执行结果，包含回复文本、结构化数据和引用来源
     */
    private AssistantExecutionResult executeAssistant(
            Long userId,
            AssistantChatRequest safeRequest,
            String model,
            UserMessage userMessage
    ) {
        requireKnowledgeBaseReadableIfNeeded(safeRequest);
        // CHAT 和 KB_SEARCH 都统一走 Agent。KB_SEARCH 模式下，Agent 会通过知识库 Tool 获取证据。
        // userMessage 已包含图片 Media（若有），由 Agent 透传给模型。
        AssistantAgentResult agentResult = assistantAgentFacade.chat(
                userId,
                safeRequest.sessionId(),
                safeRequest.toolMode(),
                safeRequest.groupId(),
                userMessage,
                model
        );
        return new AssistantExecutionResult(agentResult.reply(), null, agentResult.citations());
    }

    /**
     * 执行流式 Agent 调用。
     * <p>根据工具模式判断是否需要校验知识库可读权限，然后通过 {@link ChatStreamExecutor}
     * 执行 Agent 流式调用，模型输出的每一段 delta 回调给 {@code deltaConsumer}。</p>
     *
     * @param userId        当前用户ID
     * @param safeRequest   已校验的聊天请求体
     * @param deltaConsumer delta 文本片段消费回调
     * @param streamExecutor 流式执行器，封装 Agent 流式调用逻辑
     * @return Agent 执行结果，包含完整回复文本、结构化数据和引用来源
     */
    private AssistantExecutionResult executeAssistantStreaming(
            Long userId,
            AssistantChatRequest safeRequest,
            Consumer<String> deltaConsumer,
            ChatStreamExecutor streamExecutor
    ) {
        if (safeRequest.toolMode() == AssistantToolMode.CHAT) {
            // 仅对话流式模式下，delta 直接来自 AgentFacade.streamChat 的模型流输出。
            AssistantAgentResult agentResult = streamExecutor.execute(deltaConsumer);
            return new AssistantExecutionResult(agentResult.reply(), null, agentResult.citations());
        }
        requireKnowledgeBaseReadableIfNeeded(safeRequest);
        AssistantAgentResult agentResult = streamExecutor.execute(deltaConsumer);
        return new AssistantExecutionResult(agentResult.reply(), null, agentResult.citations());
    }

    /**
     * 保存用户消息到数据库。
     * <p>将聊天请求中的消息内容持久化为 {@code USER} 角色的消息记录。</p>
     *
     * @param userId      当前用户ID
     * @param safeRequest 已校验的聊天请求体
     */
    private void saveUserMessage(Long userId, AssistantChatRequest safeRequest) {
        List<ChatMedia> media = resolveMedia(safeRequest);
        assistantConversationService.saveUserMessage(
                userId,
                new AssistantMessageCreateDTO(
                        safeRequest.sessionId(),
                        safeRequest.toolMode(),
                        safeRequest.groupId(),
                        safeRequest.message(),
                        null,
                        media
                )
        );
    }

    /** resolve request media; prefers {@code media}, falls back to legacy imageUrls */
    private List<ChatMedia> resolveMedia(AssistantChatRequest request) {
        List<ChatMedia> media = request.media();
        if (media != null && !media.isEmpty()) {
            return chatMediaService.validateSingleKind(media);
        }
        if (request.imageUrls() == null || request.imageUrls().isEmpty()) {
            return List.of();
        }
        return request.imageUrls().stream()
                .filter(u -> u != null && !u.isBlank())
                .map(u -> ChatMedia.image(u.trim()))
                .toList();
    }

    /**
     * 保存助手回复消息到数据库。
     * <p>将 Agent 执行结果中的回复文本和结构化数据持久化为 {@code ASSISTANT} 角色的消息记录。</p>
     *
     * @param userId          当前用户ID
     * @param safeRequest     已校验的聊天请求体
     * @param executionResult Agent 执行结果
     * @return 保存后的助手消息视图对象
     */
    private AssistantMessageVO saveAssistantMessage(
            Long userId,
            AssistantChatRequest safeRequest,
            AssistantExecutionResult executionResult
    ) {
        return assistantConversationService.saveAssistantMessage(
                userId,
                new AssistantMessageCreateDTO(
                        safeRequest.sessionId(),
                        safeRequest.toolMode(),
                        safeRequest.groupId(),
                        executionResult.reply(),
                        executionResult.structuredPayload(),
                        null
                )
        );
    }

    /**
     * 按需校验知识库可读权限。
     * <p>当工具模式为 {@code KB_SEARCH} 时，校验当前用户对目标知识库组的可读权限。</p>
     *
     * @param safeRequest 已校验的聊天请求体
     */
    private void requireKnowledgeBaseReadableIfNeeded( AssistantChatRequest safeRequest) {
        if (safeRequest.toolMode() == AssistantToolMode.KB_SEARCH) {
            groupAccessGateway.requireGroupReadable( safeRequest.groupId());
        }
    }

    /**
     * Token 估算：基于字符数除以 4 的简化估算。
     * <p>ReactAgent 框架不直接暴露 token usage，因此采用估算方式。
     * 未来若框架支持精确 token 返回，可替换为精确值。</p>
     */
    private int estimateTokens(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        return text.length() / TOKEN_ESTIMATE_DIVISOR;
    }

    /**
     * 记录 LLM 用量。
     * <p>统计记录通过 try-catch 保护，确保不影响主业务流程。</p>
     */
    private void recordUsage(
            Long userId,
            Long groupId,
            Long sessionId,
            String endpoint,
            String userMessage,
            String reply,
            long startTime,
            boolean success,
            String errorMessage,
            String model
    ) {
        try {
            long latencyMs = System.currentTimeMillis() - startTime;
            int promptTokens = estimateTokens(userMessage);
            int completionTokens = estimateTokens(reply);
            int totalTokens = promptTokens + completionTokens;
            String modelName = (model == null || model.isBlank())
                    ? chatModelService.getDefaultModel()
                    : model;

            BigDecimal costAmount = llmCostCalculator.calculate(modelName, promptTokens, completionTokens);

            LlmUsageRecordDTO record = LlmUsageRecordDTO.builder()
                    .userId(userId)
                    .groupId(groupId)
                    .module(LlmModule.ASSISTANT)
                    .endpoint(endpoint)
                    .sessionId(sessionId != null ? sessionId.toString() : null)
                    .promptTokens(promptTokens)
                    .completionTokens(completionTokens)
                    .totalTokens(totalTokens)
                    .isEstimated(true)
                    .costAmount(costAmount)
                    .latencyMs(latencyMs)
                    .success(success)
                    .errorMessage(errorMessage)
                    .modelName(modelName)
                    .build();

            llmUsageCollector.record(record);

            if (log.isDebugEnabled()) {
                log.debug("Assistant LLM 用量已记录: endpoint={}, success={}, promptTokens={}, completionTokens={}, totalTokens={}, latencyMs={}",
                        endpoint, success, promptTokens, completionTokens, totalTokens, latencyMs);
            }
        } catch (Exception e) {
            log.warn("Assistant LLM 用量记录失败，不影响主流程: {}", e.getMessage(), e);
        }
    }

    /**
     * Agent 执行结果内部记录。
     * <p>封装 Agent 调用返回的完整回复文本、结构化负载和引用来源列表。</p>
     *
     * @param reply             Agent 生成的完整回复文本
     * @param structuredPayload 结构化负载（如 JSON），可能为 {@code null}
     * @param citations         引用来源列表，可能为 {@code null}
     */
    private record AssistantExecutionResult(
            String reply,
            String structuredPayload,
            List<com.lili.rag.qa.model.vo.AskQuestionResponse.Citation> citations
    ) {
    }

    /**
     * 聊天流式执行器函数式接口。
     * <p>封装 Agent 流式调用的具体逻辑，将模型输出的 delta 文本通过 {@code deltaConsumer} 逐段回调。</p>
     */
    @FunctionalInterface
    public interface ChatStreamExecutor {

        /**
         * 执行流式 Agent 调用。
         *
         * @param deltaConsumer 用于接收模型输出的每一段 delta 文本的消费回调
         * @return Agent 调用结果，包含完整回复文本和引用来源
         */
        AssistantAgentResult execute(Consumer<String> deltaConsumer);
    }
}
