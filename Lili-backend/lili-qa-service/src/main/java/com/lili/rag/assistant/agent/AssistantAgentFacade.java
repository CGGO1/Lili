package com.lili.rag.assistant.agent;

import com.alibaba.cloud.ai.graph.NodeOutput;
import com.alibaba.cloud.ai.graph.RunnableConfig;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.exception.GraphRunnerException;
import com.alibaba.cloud.ai.graph.streaming.OutputType;
import com.alibaba.cloud.ai.graph.streaming.StreamingOutput;
import com.lili.rag.assistant.model.enums.AssistantToolMode;
import com.lili.rag.assistant.model.vo.chat.AssistantAgentResult;
import com.lili.rag.assistant.support.config.AssistantPromptContextBuilder;
import com.lili.rag.assistant.support.config.AssistantRunnableConfigFactory;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.metrics.collector.AgentUsageCollector;
import com.lili.rag.metrics.model.dto.AgentUsageRecordDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 助手 Agent 门面服务。
 * <p>封装 ReactAgent 的调用逻辑，提供同步聊天和流式聊天的统一入口。</p>
 * <p>负责构建运行时 instruction 和 RunnableConfig，处理 Agent 调用结果，
 * 并在调用失败时转换为业务异常抛出。</p>
 */
@Component
public class AssistantAgentFacade {

    private static final Logger log = LoggerFactory.getLogger(AssistantAgentFacade.class);

    private final AssistantReactAgentFactory assistantReactAgentFactory;
    private final AssistantRunnableConfigFactory assistantRunnableConfigFactory;
    private final AssistantPromptContextBuilder assistantPromptContextBuilder;
    private final AgentUsageCollector agentUsageCollector;

    public AssistantAgentFacade(
            AssistantReactAgentFactory assistantReactAgentFactory,
            AssistantRunnableConfigFactory assistantRunnableConfigFactory,
            AssistantPromptContextBuilder assistantPromptContextBuilder,
            AgentUsageCollector agentUsageCollector
    ) {
        this.assistantReactAgentFactory = assistantReactAgentFactory;
        this.assistantRunnableConfigFactory = assistantRunnableConfigFactory;
        this.assistantPromptContextBuilder = assistantPromptContextBuilder;
        this.agentUsageCollector = agentUsageCollector;
    }

    /**
     * 同步聊天。
     * <p>基于用户输入、会话上下文和工具模式构建 instruction，通过 ReactAgent
     * 同步执行对话，返回助手的文本回复和引用列表。</p>
     *
     * @param userId      当前用户 ID
     * @param sessionId   当前会话 ID
     * @param toolMode    工具模式（CHAT 仅对话 / KB_SEARCH 知识库检索）
     * @param groupId     知识库组 ID，CHAT 模式下可传 {@code null}
     * @param userMessage 用户输入的文本
     * @param model       本次对话使用的模型 ID，传 {@code null} 时使用全局默认模型
     * @return 包含助手回复文本和引用列表的结果对象
     * @throws com.lili.rag.common.exception.BusinessException 当 Agent 调用失败或返回内容为空时
     */
    public AssistantAgentResult chat(
            Long userId,
            Long sessionId,
            AssistantToolMode toolMode,
            Long groupId,
            UserMessage userMessage,
            String model
    ) {
        // 这里把“仅对话模式”的运行时输入收口成两部分：
        // 1) instruction：系统提示词
        // 2) runnableConfig：session/user/toolMode 等 metadata，供 hooks 在 BEFORE_MODEL 阶段读取
        String instruction = assistantPromptContextBuilder.buildChatInstruction(
                userId,
                sessionId,
                toolMode,
                groupId
        );
        RunnableConfig runnableConfig = assistantRunnableConfigFactory.create(
                userId,
                sessionId,
                toolMode,
                groupId
        );
        // 当前虽然是“仅对话模式”，底层仍然使用 ReactAgent，只是 system prompt 已改成纯对话风格。
        AssistantKnowledgeBaseToolResultHolder resultHolder = new AssistantKnowledgeBaseToolResultHolder();
        // 图片等媒体内容通过 OpenAI 兼容的 image_url content part 发送（当前栈无视觉模型时会在上层拦截）。
        boolean multimodal = userMessage.getMedia() != null && !userMessage.getMedia().isEmpty();
        ReactAgent agent = assistantReactAgentFactory.createAgent(instruction, toolMode, groupId, resultHolder, model, multimodal);
        AssistantMessage assistantMessage;
        long startNano = System.nanoTime();
        int toolCallCount = 0;
        boolean success = false;
        String errorMessage = null;
        try {
            assistantMessage = agent.call(userMessage, runnableConfig);
            if (assistantMessage != null && assistantMessage.getToolCalls() != null) {
                toolCallCount = assistantMessage.getToolCalls().size();
            }
            success = true;
        } catch (GraphRunnerException exception) {
            errorMessage = exception.getMessage();
            throw new BusinessException("助手调用失败", exception);
        } finally {
            long latencyMs = (System.nanoTime() - startNano) / 1_000_000;
            recordAgentUsage(userId, sessionId, toolMode, groupId, model, "assistant/chat",
                    toolCallCount, latencyMs, success, errorMessage);
        }
        if (log.isDebugEnabled()) {
            log.debug(
                    "AssistantAgentFacade.chat result. userId={}, sessionId={}, toolMode={}, groupId={}, text={}, hasToolCalls={}, toolCallCount={}",
                    userId,
                    sessionId,
                    toolMode,
                    groupId,
                    assistantMessage == null ? null : abbreviate(assistantMessage.getText()),
                    assistantMessage != null && assistantMessage.hasToolCalls(),
                    assistantMessage == null || assistantMessage.getToolCalls() == null ? 0 : assistantMessage.getToolCalls().size()
            );
        }
        if (assistantMessage == null || assistantMessage.getText() == null || assistantMessage.getText().isBlank()) {
            throw new BusinessException("助手返回内容为空");
        }
        return new AssistantAgentResult(assistantMessage.getText(), resultHolder.currentCitations());
    }

    /**
     * 同步聊天（带历史上下文）。
     * <p>与 {@link #chat} 类似，但允许调用方显式传入多轮对话历史，
     * 用于自身会话存储与助手 {@code assistant_messages} 表解耦的场景（如群组聊天室机器人）。</p>
     * <p>历史消息会作为附加上下文排在 {@code currentUserMessage} 之前一并提交给模型；
     * 当 {@code sessionId} 为特殊值（{@code <= 0}，如聊天室机器人）时，短期记忆 Hook 会原样透传
     * 传入的消息列表，因此这里注入的历史上下文会被模型完整看到。</p>
     *
     * @param userId              当前用户 ID
     * @param sessionId           当前会话 ID（聊天室场景传 {@code -1L} 以跳过助手会话表加载）
     * @param toolMode            工具模式（CHAT 仅对话 / KB_SEARCH 知识库检索）
     * @param groupId             知识库组 ID，CHAT 模式下可传 {@code null}
     * @param history             历史消息列表（按时间升序），作为上下文注入，可为 {@code null} 或空
     * @param currentUserMessage  当前用户输入（追加在历史之后，作为本轮问题）
     * @param model               本次对话使用的模型 ID，传 {@code null} 时使用全局默认模型
     * @return 包含助手回复文本和引用列表的结果对象
     * @throws com.lili.rag.common.exception.BusinessException 当 Agent 调用失败或返回内容为空时
     */
    public AssistantAgentResult chatWithHistory(
            Long userId,
            Long sessionId,
            AssistantToolMode toolMode,
            Long groupId,
            List<Message> history,
            UserMessage currentUserMessage,
            String model
    ) {
        String instruction = assistantPromptContextBuilder.buildChatInstruction(
                userId,
                sessionId,
                toolMode,
                groupId
        );
        RunnableConfig runnableConfig = assistantRunnableConfigFactory.create(
                userId,
                sessionId,
                toolMode,
                groupId
        );
        AssistantKnowledgeBaseToolResultHolder resultHolder = new AssistantKnowledgeBaseToolResultHolder();
        boolean multimodal = currentUserMessage.getMedia() != null && !currentUserMessage.getMedia().isEmpty();
        ReactAgent agent = assistantReactAgentFactory.createAgent(instruction, toolMode, groupId, resultHolder, model, multimodal);
        List<Message> messages = new ArrayList<>();
        if (history != null) {
            messages.addAll(history);
        }
        messages.add(currentUserMessage);
        AssistantMessage assistantMessage;
        long startNano = System.nanoTime();
        int toolCallCount = 0;
        boolean success = false;
        String errorMessage = null;
        try {
            assistantMessage = agent.call(messages, runnableConfig);
            if (assistantMessage != null && assistantMessage.getToolCalls() != null) {
                toolCallCount = assistantMessage.getToolCalls().size();
            }
            success = true;
        } catch (GraphRunnerException exception) {
            errorMessage = exception.getMessage();
            throw new BusinessException("助手调用失败", exception);
        } finally {
            long latencyMs = (System.nanoTime() - startNano) / 1_000_000;
            recordAgentUsage(userId, sessionId, toolMode, groupId, model, "assistant/chat/history",
                    toolCallCount, latencyMs, success, errorMessage);
        }
        if (assistantMessage == null || assistantMessage.getText() == null || assistantMessage.getText().isBlank()) {
            throw new BusinessException("助手返回内容为空");
        }
        return new AssistantAgentResult(assistantMessage.getText(), resultHolder.currentCitations());
    }

    /**
     * 流式聊天。
     * <p>与 {@link #chat} 类似，但通过 ReactAgent 的流式接口执行对话，
     * 模型生成的文本增量会通过 {@code deltaConsumer} 逐段推送给调用方。</p>
     * <p>内部处理流式节点的输出拼接与去重，确保最终返回完整的助手回复。</p>
     *
     * @param userId        当前用户 ID
     * @param sessionId     当前会话 ID
     * @param toolMode      工具模式（CHAT 仅对话 / KB_SEARCH 知识库检索）
     * @param groupId       知识库组 ID，CHAT 模式下可传 {@code null}
     * @param userMessage   用户输入的文本
     * @param model         本次对话使用的模型 ID，传 {@code null} 时使用全局默认模型
     * @param deltaConsumer 流式文本增量回调，每个增量片段都会调用此回调
     * @return 包含助手完整回复文本和引用列表的结果对象
     * @throws com.lili.rag.common.exception.BusinessException 当 Agent 调用失败或返回内容为空时
     */
    public AssistantAgentResult streamChat(
            Long userId,
            Long sessionId,
            AssistantToolMode toolMode,
            Long groupId,
            UserMessage userMessage,
            String model,
            Consumer<String> deltaConsumer
    ) {
        String instruction = assistantPromptContextBuilder.buildChatInstruction(
                userId,
                sessionId,
                toolMode,
                groupId
        );
        RunnableConfig runnableConfig = assistantRunnableConfigFactory.create(
                userId,
                sessionId,
                toolMode,
                groupId
        );
        AssistantKnowledgeBaseToolResultHolder resultHolder = new AssistantKnowledgeBaseToolResultHolder();
        // 图片等媒体内容通过 OpenAI 兼容的 image_url content part 发送（当前栈无视觉模型时会在上层拦截）。
        boolean multimodal = userMessage.getMedia() != null && !userMessage.getMedia().isEmpty();
        ReactAgent agent = assistantReactAgentFactory.createAgent(instruction, toolMode, groupId, resultHolder, model, multimodal);
        StringBuilder finalReply = new StringBuilder();
        long startNano = System.nanoTime();
        boolean success = false;
        String errorMessage = null;
        try {
            // stream() 返回的是图执行过程中的节点输出，这里只抽取模型实际产出的文本 delta。
            Flux<NodeOutput> stream = agent.stream(userMessage, runnableConfig);
            stream.doOnNext(output -> handleStreamingOutput(output, deltaConsumer, finalReply))
                    .blockLast();
            success = true;
        } catch (GraphRunnerException exception) {
            errorMessage = exception.getMessage();
            throw new BusinessException("助手调用失败", exception);
        } finally {
            long latencyMs = (System.nanoTime() - startNano) / 1_000_000;
            // 流式路径下工具调用数暂不可见（增量事件未聚合），记为 0。
            recordAgentUsage(userId, sessionId, toolMode, groupId, model, "assistant/chat/stream",
                    0, latencyMs, success, errorMessage);
        }
        String reply = finalReply.toString().trim();
        if (log.isDebugEnabled()) {
            log.debug(
                    "AssistantAgentFacade.streamChat result. userId={}, sessionId={}, toolMode={}, groupId={}, reply={}, citationCount={}",
                    userId,
                    sessionId,
                    toolMode,
                    groupId,
                    abbreviate(reply),
                    resultHolder.currentCitations().size()
            );
        }
        if (reply.isBlank()) {
            throw new BusinessException("助手返回内容为空");
        }
        return new AssistantAgentResult(reply, resultHolder.currentCitations());
    }

    private void handleStreamingOutput(
            NodeOutput output,
            Consumer<String> deltaConsumer,
            StringBuilder finalReply
    ) {
        if (!(output instanceof StreamingOutput streamingOutput)) {
            return;
        }
        OutputType type = streamingOutput.getOutputType();
        Message message = streamingOutput.message();
        if (!(message instanceof AssistantMessage assistantMessage)) {
            return;
        }
        if (type == OutputType.AGENT_MODEL_STREAMING) {
            // 正常流式路径下，模型边生成边向前端透传文本。
            String delta = normalizeStreamingDelta(assistantMessage.getText(), finalReply.toString());
            if (delta.isBlank()) {
                return;
            }
            finalReply.append(delta);
            deltaConsumer.accept(delta);
            return;
        }
        if (type == OutputType.AGENT_MODEL_FINISHED
                && !assistantMessage.hasToolCalls()
                && finalReply.isEmpty()) {
            // 某些情况下模型不会走 streaming delta，而是一次性在 finished 节点返回完整文本，这里兜底补发。
            String fullText = assistantMessage.getText();
            if (fullText == null || fullText.isBlank()) {
                return;
            }
            finalReply.append(fullText);
            deltaConsumer.accept(fullText);
        }
    }

    private String normalizeStreamingDelta(String candidateText, String accumulatedReply) {
        if (candidateText == null || candidateText.isBlank()) {
            return "";
        }
        if (accumulatedReply.isEmpty()) {
            return candidateText;
        }
        // Spring AI Alibaba 的流式节点在某些模型下会反复返回“截至当前的全文”，
        // 这里需要把累计前缀裁掉，转换成真正的增量 delta，再交给前端做 append。
        if (candidateText.startsWith(accumulatedReply)) {
            return candidateText.substring(accumulatedReply.length());
        }
        return candidateText;
    }

    private String abbreviate(String text) {
        if (text == null) {
            return null;
        }
        String normalized = text.replace("\r\n", "\n").replace('\n', ' ').trim();
        if (normalized.length() > 200) {
            return normalized.substring(0, 200) + "...";
        }
        return normalized;
    }

    /**
     * 旁路记录 Agent 调用运行情况（异步、容错）。
     * <p>不抛异常、不影响主链路；统计写入失败仅记日志。</p>
     */
    private void recordAgentUsage(Long userId, Long sessionId, AssistantToolMode toolMode, Long groupId,
                                  String model, String endpoint, int toolCallCount, long latencyMs,
                                  boolean success, String errorMessage) {
        try {
            agentUsageCollector.record(AgentUsageRecordDTO.builder()
                    .userId(userId)
                    .groupId(groupId)
                    .sessionId(sessionId == null ? null : String.valueOf(sessionId))
                    .toolMode(toolMode == null ? null : toolMode.name())
                    .endpoint(endpoint)
                    .model(model)
                    .toolCallCount(toolCallCount)
                    .latencyMs(latencyMs)
                    .success(success)
                    .errorMessage(errorMessage)
                    .build());
        } catch (Exception e) {
            log.warn("Agent 调用埋点记录失败(已忽略): {}", e.getMessage());
        }
    }
}
