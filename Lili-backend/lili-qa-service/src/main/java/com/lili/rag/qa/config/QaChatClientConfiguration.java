package com.lili.rag.qa.config;

import com.lili.rag.qa.agent.AgentPromptProvider;
import com.lili.rag.qa.rag.ReadyChunkDocumentRetriever;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.generation.augmentation.ContextualQueryAugmenter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

/**
 * 知识问答 ChatClient 配置类。
 * <p>
 * 配置问答流程所需的大模型客户端、Prompt 模板和 RAG 检索增强顾问。
 * 包括：系统提示词、用户提示词、RAG 上下文提示词和检索增强顾问。
 * </p>
 */
@Configuration
public class QaChatClientConfiguration {

    /**
     * 创建问答专用的 ChatClient。
     * <p>
     * 默认配置系统提示词和 RAG 检索增强顾问，
     * 使得每次问答请求自动触发知识库检索并将结果注入上下文。
     * </p>
     *
     * @param chatClientBuilder      Spring AI 提供的 ChatClient 构造器
     * @param qaSystemPromptTemplate 系统提示词模板，定义模型的角色和回答规范
     * @param qaRetrievalAdvisor      RAG 检索增强顾问
     * @return 配置完成的 ChatClient 实例
     */
    @Bean
    public ChatClient qaChatClient(
            ChatClient.Builder chatClientBuilder,
            @Qualifier("qaSystemPromptTemplate") PromptTemplate qaSystemPromptTemplate,
            AgentPromptProvider agentPromptProvider,
            @Qualifier("qaRetrievalAdvisor") RetrievalAugmentationAdvisor qaRetrievalAdvisor
    ) {
        // 注意：这里不调用 PromptTemplate.render()，而是用普通字符串替换注入 agent 内容，
        // 避免 StringTemplate 渲染器对模板内花括号的处理差异导致解析失败（模板其余部分保持原样）。
        String renderedSystem = qaSystemPromptTemplate.getTemplate()
                .replace("{agentDomainConstraints}", agentPromptProvider.getQaDomainConstraints())
                .replace("{agentAccuracyRedLines}", agentPromptProvider.getQaAccuracyRedLines());
        return chatClientBuilder
                .defaultSystem(renderedSystem)
                .defaultAdvisors(qaRetrievalAdvisor)
                .build();
    }

    /**
     * 流式问答专用 ChatClient。
     * <p>
     * 刻意 <b>不设置</b> defaultSystem（不绑定 system.st 的「请严格输出 JSON」约束）。
     * 流式分支 {@code QaChatService.askStream} 已在 Prompt 中显式注入纯文本 SystemMessage，
     * 若这里仍带 defaultSystem，ChatClient 会把两条 system 指令追加发送，模型会按先到的
     * JSON 约束输出，导致前端收到裸 JSON 而非自然语言回答。
     * </p>
     * <p>
     * 注意：必须用 {@code ChatClient.builder(chatModel)} 新建 builder，绝不能复用注入的
     * chatClientBuilder——它是单例且 defaultSystem 会原地修改它，复用会再次带回 JSON 约束。
     * </p>
     */
    @Bean
    public ChatClient qaStreamChatClient(
            ChatModel chatModel,
            @Qualifier("qaRetrievalAdvisor") RetrievalAugmentationAdvisor qaRetrievalAdvisor
    ) {
        return ChatClient.builder(chatModel)
                .defaultAdvisors(qaRetrievalAdvisor)
                .build();
    }

    /**
     * 反思 / 评测专用 ChatClient（领域相关性评分 CRAG、答案支撑自检 Self-RAG 共用）。
     * <p>
     * 刻意<b>不绑定</b> {@code system.st} 的 JSON 输出约束，也<b>不挂</b>检索增强顾问，
     * 避免反思调用再次触发知识库检索、或被 JSON 约束逼成裸 JSON 输出。
     * grading 类任务需要自由文本 / JSON 输出，由调用方在 prompt 中自行约束。
     * </p>
     */
    @Bean
    public ChatClient qaGraderChatClient(ChatModel chatModel) {
        return ChatClient.builder(chatModel).build();
    }

    /**
     * 视觉问答专用 ChatClient（智谱 GLM-4.6V-Flash）。
     * <p>与 {@link #qaChatClient(ChatClient.Builder, PromptTemplate, RetrievalAugmentationAdvisor)}
     * 保持一致的默认 System Prompt 与 RAG 检索增强，仅切换底层模型端点；
     * 用户上传图片时由 {@code QaChatService} 按视觉模型 ID 路由到本客户端。</p>
     */
    @Bean
    public ChatClient visionChatClient(
            @Qualifier("glmVisionChatModel") ChatModel visionChatModel,
            @Qualifier("qaSystemPromptTemplate") PromptTemplate qaSystemPromptTemplate,
            @Qualifier("qaRetrievalAdvisor") RetrievalAugmentationAdvisor qaRetrievalAdvisor
    ) {
        return ChatClient.builder(visionChatModel)
                .defaultSystem(qaSystemPromptTemplate.getTemplate())
                .defaultAdvisors(qaRetrievalAdvisor)
                .build();
    }

    /**
     * 视觉问答流式 ChatClient（智谱 GLM-4.6V-Flash）。
     * <p>与 {@link #qaStreamChatClient(ChatModel, RetrievalAugmentationAdvisor)} 一致，
     * 不绑定 defaultSystem（流式分支由 {@code QaChatService.askStream} 显式注入纯文本 SystemMessage），
     * 仅保留 RAG 检索增强 advisor。</p>
     */
    @Bean
    public ChatClient visionStreamChatClient(
            @Qualifier("glmVisionChatModel") ChatModel visionChatModel,
            @Qualifier("qaRetrievalAdvisor") RetrievalAugmentationAdvisor qaRetrievalAdvisor
    ) {
        return ChatClient.builder(visionChatModel)
                .defaultAdvisors(qaRetrievalAdvisor)
                .build();
    }

    /**
     * 加载系统提示词模板，定义大模型的角色和回答规范。
     * <p>模板文件路径：{@code prompts/qa/system.st}</p>
     *
     * @return 系统提示词模板
     */
    @Bean
    public PromptTemplate qaSystemPromptTemplate() {
        return PromptTemplate.builder()
                .resource(new ClassPathResource("prompts/qa/system.st"))
                .build();
    }

    /**
     * 加载用户提示词模板，用于构造发送给大模型的用户消息。
     * <p>模板文件路径：{@code prompts/qa/user.st}，支持变量插值（问题、证据等级等）。</p>
     *
     * @return 用户提示词模板
     */
    @Bean
    public PromptTemplate qaUserPromptTemplate() {
        return PromptTemplate.builder()
                .resource(new ClassPathResource("prompts/qa/user.st"))
                .build();
    }

    /**
     * 加载 RAG 上下文提示词模板，用于将检索到的文档切片注入大模型上下文。
     * <p>模板文件路径：{@code prompts/qa/rag-context.st}</p>
     *
     * @return RAG 上下文提示词模板
     */
    @Bean
    public PromptTemplate qaRagContextPromptTemplate() {
        return PromptTemplate.builder()
                .resource(new ClassPathResource("prompts/qa/rag-context.st"))
                .build();
    }

    /**
     * 配置 RAG 检索增强顾问。
     * <p>
     * 将文档检索器和上下文增强器组装为顾问，
     * 在每次问答时自动检索知识库并将结果注入 Prompt。
     * {@code allowEmptyContext = true} 表示即使无检索结果也不会报错。
     * </p>
     *
     * @param readyChunkDocumentRetriever 文档检索器，负责从知识库检索相关文档切片
     * @param qaRagContextPromptTemplate  RAG 上下文提示词模板
     * @return RAG 检索增强顾问
     */
    @Bean("qaRetrievalAdvisor")
    public RetrievalAugmentationAdvisor qaRetrievalAdvisor(
            ReadyChunkDocumentRetriever readyChunkDocumentRetriever,
            @Qualifier("qaRagContextPromptTemplate") PromptTemplate qaRagContextPromptTemplate
    ) {
        return RetrievalAugmentationAdvisor.builder()
                .documentRetriever(readyChunkDocumentRetriever)
                .queryAugmenter(new ContextualQueryAugmenter.Builder()
                        .allowEmptyContext(true)
                        .promptTemplate(qaRagContextPromptTemplate)
                        .build())
                .build();
    }
}
