package com.lili.rag.assistant.agent;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.agent.ReactAgent;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.lili.rag.assistant.memory.AssistantShortTermMemoryHook;
import com.lili.rag.assistant.model.enums.AssistantToolMode;
import com.lili.rag.chat.service.ChatModelService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 助手 React Agent 工厂。
 * <p>负责创建配置好的 {@link ReactAgent} 实例，根据不同的工具模式（CHAT/KB_SEARCH）
 * 动态添加知识库检索工具和方法工具上下文。</p>
 */
@Component
public class AssistantReactAgentFactory {

    // KB_SEARCH 至少需要经历“模型决定调工具 -> 工具执行 -> 模型基于工具结果生成最终回答”，
    // 递归上限过小会导致图在最终回答前被截断，返回空 AssistantMessage。
    private static final int AGENT_RECURSION_LIMIT = 10;

    private final ChatModel chatModel;
    private final ChatModel visionChatModel;
    private final AssistantShortTermMemoryHook assistantShortTermMemoryHook;
    private final AssistantKnowledgeBaseTool assistantKnowledgeBaseTool;
    private final ChatModelService chatModelService;

    public AssistantReactAgentFactory(
            @Qualifier("openAiChatModel") ChatModel chatModel,
            @Qualifier("glmVisionChatModel") ChatModel visionChatModel,
            AssistantShortTermMemoryHook assistantShortTermMemoryHook,
            AssistantKnowledgeBaseTool assistantKnowledgeBaseTool,
            ChatModelService chatModelService
    ) {
        this.chatModel = chatModel;
        this.visionChatModel = visionChatModel;
        this.assistantShortTermMemoryHook = assistantShortTermMemoryHook;
        this.assistantKnowledgeBaseTool = assistantKnowledgeBaseTool;
        this.chatModelService = chatModelService;
    }

    /**
     * 创建配置好的 ReactAgent 实例。
     * <p>根据指定的 instruction、工具模式和知识库组 ID 构建 Agent，
     * CHAT 模式下仅配置对话能力，KB_SEARCH 模式下额外注入知识库检索工具及其上下文。</p>
     * <p>Agent 配置了短期记忆 Hook、检查点保存器和递归上限，
     * 确保单次调用能完成"模型推理 → 工具执行 → 最终回复"的完整链路。</p>
     *
     * @param instruction  系统提示词，设定 Agent 的角色和行为规范
     * @param toolMode     工具模式（CHAT 仅对话 / KB_SEARCH 知识库检索）
     * @param groupId      知识库组 ID，仅 KB_SEARCH 模式生效，CHAT 模式可传 {@code null}
     * @param resultHolder 知识库检索结果持有器，用于跨步骤传递检索引用
     * @param model        对话模型 ID（null 使用 yml 默认值）
     * @return 构建完成的 ReactAgent 实例
     */
    public ReactAgent createAgent(
            String instruction,
            AssistantToolMode toolMode,
            Long groupId,
            AssistantKnowledgeBaseToolResultHolder resultHolder,
            String model,
            boolean multimodal
    ) {
        // 多模态（携带图片）或用户显式选择视觉模型时，切换到智谱 GLM-4.6V-Flash 专用 ChatModel；
        // 否则继续使用主对话模型（智谱 GLM-4.7-Flash）。
        boolean useVisionModel = multimodal || chatModelService.isVisionModel(model);
        ChatModel effectiveModel = useVisionModel ? visionChatModel : chatModel;
        // 当前"仅对话模式"仍复用 ReactAgent 运行时：
        // system prompt 与短期上下文保留，长期记忆工具已整体移除。
        com.alibaba.cloud.ai.graph.agent.Builder builder = ReactAgent.builder()
                .name("assistant_chat_agent")
                .model(effectiveModel)
                .instruction(instruction)
                .hooks(assistantShortTermMemoryHook)
                .compileConfig(CompileConfig.builder()
                        .recursionLimit(AGENT_RECURSION_LIMIT)
                        .build())
                // MemorySaver 只负责图运行态的 checkpoint，不是正式业务记忆的事实源。
                .saver(new MemorySaver());
        if (model != null && !model.isBlank()) {
            // Builder.chatOptions(ChatOptions) 会作为底层 ChatClient 的默认选项，从而覆盖 yml 中配置的模型名。
            // 未显式设置的字段（temperature 等）为 null，会在调用时回落到 ChatModel 的默认选项。
            // Chat 走 OpenAI 兼容端点：图片由 Spring AI 自动转成 OpenAI 标准的 image_url
            // content part 随消息发送，OpenAI 兼容模式下会自动携带多模态，不需要显式开 multiModel 开关。
            builder.chatOptions(OpenAiChatOptions.builder()
                    .model(model.trim())
                    // 关闭思考链提速（部分模型默认先推理再回答）
                    .extraBody(Map.of("thinking", Map.of("type", "disabled")))
                    .build());
        }
        if (toolMode == AssistantToolMode.KB_SEARCH) {
            builder.methodTools(assistantKnowledgeBaseTool)
                    .toolContext(Map.of(
                            AssistantKnowledgeBaseTool.GROUP_ID_CONTEXT_KEY, groupId,
                            AssistantKnowledgeBaseTool.RESULT_HOLDER_CONTEXT_KEY, resultHolder
                    ));
        }
        return builder.build();
    }

    /**
     * 创建 Agent（兼容旧签名，使用默认模型，非多模态）。
     */
    public ReactAgent createAgent(
            String instruction,
            AssistantToolMode toolMode,
            Long groupId,
            AssistantKnowledgeBaseToolResultHolder resultHolder
    ) {
        return createAgent(instruction, toolMode, groupId, resultHolder, null, false);
    }
}
