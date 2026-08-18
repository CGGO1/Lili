package com.lili.rag.qa.service;

import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.assistant.support.UnsupportedCapabilityGuard;
import com.lili.rag.chat.service.ChatModelService;
import com.lili.rag.qa.agent.AgentPromptProvider;
import com.lili.rag.qa.model.EvidenceLevel;
import com.lili.rag.qa.model.KnowledgeAnswerOutput;
import com.lili.rag.qa.model.vo.AskQuestionResponse;
import com.lili.rag.qa.rag.ReadyChunkDocumentRetriever;
import com.lili.rag.qa.rag.RetrievedEvidenceBundle;
import com.lili.rag.qa.support.AnswerSupportChecker;
import com.lili.rag.qa.support.CitationAssembler;
import com.lili.rag.qa.support.EvidenceOverviewAssembler;
import com.lili.rag.qa.support.QaAnswerParser;
import com.lili.rag.qa.support.RetrievalRelevanceGrader;
import com.lili.rag.common.exception.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.content.Media;
import org.springframework.ai.document.Document;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 知识问答对话服务。
 * <p>
 * 负责执行完整的 RAG 问答流程：
 * 检索证据 → 证据充分度评估 → 构造 Prompt → 调用大模型生成结构化回答 → 组装引用。
 * 支持结构化输出失败时的原文解析回退机制。
 * </p>
 */
@Service
public class QaChatService {

        private static final Logger log = LoggerFactory.getLogger(QaChatService.class);

        /** 拒答原因编码：证据不足 */
        private static final String INSUFFICIENT_CODE = "INSUFFICIENT_EVIDENCE";
        /** 拒答原因描述：证据不足 */
        private static final String INSUFFICIENT_MESSAGE = "检索到的有效证据不足，暂不回答。";
        /** 拒答原因编码：回答格式错误 */
        private static final String FORMAT_ERROR_CODE = "ANSWER_FORMAT_ERROR";
        /** 拒答原因描述：回答格式错误 */
        private static final String FORMAT_ERROR_MESSAGE = "模型返回格式错误，无法解析回答。";

        /**
         * 构建带动态模型选项的 {@link OpenAiChatOptions}。
         *
         * @param model 模型 ID，为 null 时返回 null（使用 yml 默认值）
         */
        private static OpenAiChatOptions chatOptions(String model) {
                return chatOptions(model, false);
        }

        /**
         * 构建带动态模型选项的 {@link OpenAiChatOptions}。
         *
         * <p>Chat 走 DeepSeek OpenAI 兼容端点（https://api.deepseek.com/v1）。本地模型（bge-m3 /
         * bge-reranker）走 TEI，不需要 key。OpenAI 兼容模式下
         * <strong>无需</strong>显式开启 multiModel 开关：图片会由 Spring AI 自动序列化为
         * OpenAI 标准的 {@code image_url} content part 随消息一起发送。</p>
         *
         * @param model      模型 ID，为 null 时返回 null（使用 yml 默认值）
         * @param multimodal 是否携带图片；兼容模式下由消息体自动处理，此处不额外设置开关
         */
        private static OpenAiChatOptions chatOptions(String model, boolean multimodal) {
                if (model == null || model.isBlank()) return null;
                return OpenAiChatOptions.builder()
                        .model(model.trim())
                        // 关闭思考链：部分模型（如 GLM-4.7）默认先长篇推理再回答，禁用后直接输出、响应更快
                        .extraBody(Map.of("thinking", Map.of("type", "disabled")))
                        .build();
        }

        private final ChatClient qaChatClient;
        private final ChatClient qaStreamChatClient;
        private final ChatClient visionChatClient;
        private final ChatClient visionStreamChatClient;
        private final PromptTemplate qaUserPromptTemplate;
        private final ReadyChunkDocumentRetriever documentRetriever;
        private final QaAnswerParser answerParser;
        private final CitationAssembler citationAssembler;
        private final EvidenceOverviewAssembler evidenceOverviewAssembler;
        private final ObjectMapper objectMapper;
        private final ChatMediaService chatMediaService;
        private final ChatModelService chatModelService;
        private final UnsupportedCapabilityGuard capabilityGuard;
        private final RetrievalRelevanceGrader retrievalRelevanceGrader;
        private final AnswerSupportChecker answerSupportChecker;
        private final AgentPromptProvider agentPromptProvider;

        /**
         * 用量信息。
         */
        public record UsageInfo(Integer promptTokens, Integer completionTokens, Integer totalTokens,
                                boolean estimated, Long latencyMs) {
        }

        /**
         * 带用量信息的问答结果。
         */
        public record AskResult(
                        AskQuestionResponse response,
                        UsageInfo usage,
                        EvidenceLevel evidenceLevel,
                        List<Document> documents) {
                public AskResult(AskQuestionResponse response, UsageInfo usage) {
                        this(response, usage, null, List.of());
                }
        }

        /**
         * 内部 LLM 调用结果。
         */
        private record LlmCallResult(KnowledgeAnswerOutput output, UsageInfo usage) {
        }

        /**
         * 构造函数。
         *
         * @param qaChatClient         问答专用的 ChatClient
         * @param qaUserPromptTemplate 用户提示词模板
         * @param documentRetriever    文档检索器
         * @param answerParser         回答解析器（用于回退解析）
         * @param citationAssembler    引用组装器
         * @param objectMapper         JSON 序列化/反序列化工具
         */
        public QaChatService(
                        @Qualifier("qaChatClient") ChatClient qaChatClient,
                        @Qualifier("qaStreamChatClient") ChatClient qaStreamChatClient,
                        @Qualifier("visionChatClient") ChatClient visionChatClient,
                        @Qualifier("visionStreamChatClient") ChatClient visionStreamChatClient,
                        @Qualifier("qaUserPromptTemplate") PromptTemplate qaUserPromptTemplate,
                        ReadyChunkDocumentRetriever documentRetriever,
                        QaAnswerParser answerParser,
                        CitationAssembler citationAssembler,
                        EvidenceOverviewAssembler evidenceOverviewAssembler,
                        ObjectMapper objectMapper,
                        ChatMediaService chatMediaService,
                        ChatModelService chatModelService,
                        UnsupportedCapabilityGuard capabilityGuard,
                        RetrievalRelevanceGrader retrievalRelevanceGrader,
                        AnswerSupportChecker answerSupportChecker,
                        AgentPromptProvider agentPromptProvider) {
                this.qaChatClient = qaChatClient;
                this.qaStreamChatClient = qaStreamChatClient;
                this.visionChatClient = visionChatClient;
                this.visionStreamChatClient = visionStreamChatClient;
                this.qaUserPromptTemplate = qaUserPromptTemplate;
                this.documentRetriever = documentRetriever;
                this.answerParser = answerParser;
                this.citationAssembler = citationAssembler;
                this.evidenceOverviewAssembler = evidenceOverviewAssembler;
                this.objectMapper = objectMapper;
                this.chatMediaService = chatMediaService;
                this.chatModelService = chatModelService;
                this.capabilityGuard = capabilityGuard;
                this.retrievalRelevanceGrader = retrievalRelevanceGrader;
                this.answerSupportChecker = answerSupportChecker;
                this.agentPromptProvider = agentPromptProvider;
        }

        /**
         * 执行知识问答流程。
         * <p>
         * 1. 检索相关证据文档；<br>
         * 2. 若无证据，直接返回拒答响应；<br>
         * 3. 调用大模型生成结构化回答；<br>
         * 4. 解析失败时返回格式错误响应；<br>
         * 5. 模型拒答时返回拒答响应；<br>
         * 6. 成功回答时组装引用来源。
         * </p>
         *
         * @param groupId  群组 ID
         * @param question 用户问题
         * @return 问答响应
         */
        /**
         * 执行知识问答流程（保留旧签名以保持兼容）。
         */
        public AskQuestionResponse ask(Long groupId, String question) {
                return askWithUsage(groupId, question).response();
        }

        /**
         * 执行知识问答流程，返回带用量信息的结果。
         */
        public AskResult askWithUsage(Long groupId, String question) {
                return askWithUsage(groupId, question, null);
        }

        /**
         * 执行知识问答流程，返回带用量信息的结果（支持指定模型）。
         */
        public AskResult askWithUsage(Long groupId, String question, String model) {
                return askWithUsage(groupId, question, model, null);
        }

        /**
         * 执行知识问答流程，返回带用量信息的结果（支持指定模型与图片）。
         */
        public AskResult askWithUsage(Long groupId, String question, String model, List<ChatMedia> media) {
                long startNano = System.nanoTime();
                long startMs = System.currentTimeMillis();
                log.info("问答请求开始: groupId={}, questionLength={}, imageCount={}", groupId,
                                question != null ? question.length() : 0, media == null ? 0 : media.size());
                if (capabilityGuard.isUnsupportedRequest(question)) {
                        return new AskResult(
                                        AskQuestionResponse.answered(UnsupportedCapabilityGuard.DEFAULT_REPLY, List.of()),
                                        new UsageInfo(0, 0, 0, false, 0L));
                }
                RetrievedEvidenceBundle evidenceBundle = documentRetriever.retrieveEvidence(groupId, question);
                evidenceBundle = retrievalRelevanceGrader.grade(question, evidenceBundle);
                List<Document> documents = evidenceBundle.documents();
                log.info("证据检索完成: groupId={}, evidenceCount={}, evidenceLevel={}",
                                groupId, documents.size(), evidenceBundle.evidenceLevel());
                if (documents.isEmpty()) {
                        long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
                        log.info("问答无证据可答: groupId={}, elapsedMs={}",
                                        groupId, elapsedMs);
                        return new AskResult(
                                        AskQuestionResponse.unanswered(INSUFFICIENT_CODE, INSUFFICIENT_MESSAGE, List.of()),
                                        new UsageInfo(0, 0, 0, false, elapsedMs),
                                        evidenceBundle.evidenceLevel(),
                                        documents);
                }
                LlmCallResult result = getStructuredAnswer(groupId, question, evidenceBundle, model, media);
                long latencyMs = System.currentTimeMillis() - startMs;
                if (result.output() == null) {
                        log.warn("问答结构化输出失败: groupId={}, evidenceCount={}", groupId, documents.size());
                        return new AskResult(
                                        AskQuestionResponse.unanswered(FORMAT_ERROR_CODE, FORMAT_ERROR_MESSAGE, List.of())
                                                        .withEvidenceOverview(evidenceOverviewAssembler.assemble(documents)),
                                        new UsageInfo(result.usage.promptTokens(), result.usage.completionTokens(),
                                                        result.usage.totalTokens(), result.usage.estimated(), latencyMs),
                                        evidenceBundle.evidenceLevel(),
                                        documents);
                }
                if (!result.output().answered() || !StringUtils.hasText(result.output().answer())) {
                        log.info("模型拒答: groupId={}, reasonCode={}, reasonMessage={}",
                                        groupId, result.output().reasonCode(), result.output().reasonMessage());
                        return new AskResult(
                                        AskQuestionResponse.unanswered(result.output().reasonCode(),
                                                        result.output().reasonMessage(), List.of())
                                                        .withEvidenceOverview(evidenceOverviewAssembler.assemble(documents)),
                                        new UsageInfo(result.usage.promptTokens(), result.usage.completionTokens(),
                                                        result.usage.totalTokens(), result.usage.estimated(), latencyMs),
                                        evidenceBundle.evidenceLevel(),
                                        documents);
                }
                long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
                log.info("问答请求完成: groupId={}, answerLength={}, citationCount={}, elapsedMs={}",
                                groupId, result.output().answer().length(), documents.size(), elapsedMs);
                String finalAnswer = result.output().answer().trim();
                var support = answerSupportChecker.check(question, finalAnswer, documents);
                String answered = finalAnswer;
                if (support.shouldCaveat()) {
                        answered = finalAnswer + support.caveatText();
                }
                return new AskResult(
                                AskQuestionResponse.answered(
                                                answered,
                                                citationAssembler.assembleDocuments(documents))
                                                .withEvidenceOverview(evidenceOverviewAssembler.assemble(documents)),
                                new UsageInfo(result.usage.promptTokens(), result.usage.completionTokens(),
                                                result.usage.totalTokens(), result.usage.estimated(), latencyMs),
                                evidenceBundle.evidenceLevel(),
                                documents);
        }

        /**
         * 调用大模型获取结构化回答。
         * <p>
         * 先通过 {@code chatResponse()} 获取完整响应以提取 usage，
         * 再手动解析为结构化输出对象；失败时回退为原文解析方式。
         * </p>
         */
        private LlmCallResult getStructuredAnswer(
                        Long groupId,
                        String question,
                        RetrievedEvidenceBundle evidenceBundle,
                        String model,
                        List<ChatMedia> media) {
                Prompt userPrompt = withImages(createUserPrompt(question, evidenceBundle), media);
                boolean multimodal = media != null && !media.isEmpty();
                ChatClient client = chatModelService.isVisionModel(model) ? visionChatClient : qaChatClient;
                try {
                        var callSpec = client.prompt(userPrompt)
                                        .advisors(advisor -> advisor
                                                        .param("groupId", groupId)
                                                        .param(
                                                                        ReadyChunkDocumentRetriever.PREFETCHED_DOCUMENTS_CONTEXT_KEY,
                                                                        evidenceBundle.documents()));
                        OpenAiChatOptions opts = chatOptions(model, multimodal);
                        if (opts != null) callSpec = callSpec.options(opts);
                        ChatResponse chatResponse = callSpec.call().chatResponse();
                        String text = chatResponse.getResult().getOutput().getText();
                        UsageInfo usageInfo = extractUsageInfo(chatResponse.getMetadata().getUsage(), false);
                        KnowledgeAnswerOutput output = objectMapper.readValue(text, KnowledgeAnswerOutput.class);
                        return new LlmCallResult(output, usageInfo);
                } catch (RuntimeException | JsonProcessingException exception) {
                        log.warn(
                                        "QA structured output failed, fallback to raw content. groupId={}, evidenceCount={}",
                                        groupId,
                                        evidenceBundle.documents().size(),
                                        exception);
                        return parseFallbackAnswer(groupId, question, evidenceBundle, model, media);
                }
        }

        /**
         * 回退解析：当结构化输出失败时，调用大模型获取原始文本并用 {@link QaAnswerParser} 解析。
         */
        private LlmCallResult parseFallbackAnswer(
                        Long groupId,
                        String question,
                        RetrievedEvidenceBundle evidenceBundle,
                        String model,
                        List<ChatMedia> media) {
                Prompt userPrompt = withImages(createUserPrompt(question, evidenceBundle), media);
                boolean multimodal = media != null && !media.isEmpty();
                ChatClient client = chatModelService.isVisionModel(model) ? visionChatClient : qaChatClient;
                try {
                        var callSpec = client.prompt(userPrompt)
                                        .advisors(advisor -> advisor
                                                        .param("groupId", groupId)
                                                        .param(
                                                                        ReadyChunkDocumentRetriever.PREFETCHED_DOCUMENTS_CONTEXT_KEY,
                                                                        evidenceBundle.documents()));
                        OpenAiChatOptions opts = chatOptions(model, multimodal);
                        if (opts != null) callSpec = callSpec.options(opts);
                        ChatResponse chatResponse = callSpec.call().chatResponse();
                        String rawAnswer = chatResponse.getResult().getOutput().getText();
                        UsageInfo usageInfo = extractUsageInfo(chatResponse.getMetadata().getUsage(), false);
                        log.info(
                                        "QA raw answer fallback. groupId={}, evidenceCount={}, rawLength={}",
                                        groupId,
                                        evidenceBundle.documents().size(),
                                        rawAnswer == null ? 0 : rawAnswer.length());
                        KnowledgeAnswerOutput output = answerParser.parse(rawAnswer);
                        return new LlmCallResult(output, usageInfo);
                } catch (RuntimeException exception) {
                        log.error(
                                        "QA raw answer fallback failed. groupId={}, evidenceCount={}",
                                        groupId,
                                        evidenceBundle.documents().size(),
                                        exception);
                        return new LlmCallResult(null, new UsageInfo(0, 0, 0, false, 0L));
                }
        }

        /**
         * 将图片媒体附加到提示词的首个用户消息上（保留证据模板文本）。
         * <p>无图片时原样返回提示词。</p>
         */
        private Prompt withImages(Prompt prompt, List<ChatMedia> media) {
                if (media == null || media.isEmpty()) {
                        return prompt;
                }
                List<Media> resolvedMedia = chatMediaService.toMedia(media);
                if (resolvedMedia.isEmpty()) {
                        return prompt;
                }
                List<Message> instructions = prompt.getInstructions();
                List<Message> newInstructions = new ArrayList<>(instructions.size());
                boolean attached = false;
                for (Message m : instructions) {
                        if (!attached && m instanceof UserMessage um) {
                                String text = um.getText();
                                newInstructions.add(UserMessage.builder()
                                                .text(text == null ? "" : text)
                                                .media(resolvedMedia)
                                                .build());
                                attached = true;
                        } else {
                                newInstructions.add(m);
                        }
                }
                return new Prompt(newInstructions, prompt.getOptions());
        }

        private UsageInfo extractUsageInfo(Usage usage, boolean estimated) {
                if (usage == null) {
                        return new UsageInfo(0, 0, 0, estimated, 0L);
                }
                return new UsageInfo(
                                usage.getPromptTokens() != null ? usage.getPromptTokens() : 0,
                                usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0,
                                usage.getTotalTokens() != null ? usage.getTotalTokens() : 0,
                                estimated,
                                0L);
        }

        /**
         * 流式问答上下文，封装 token 流和检索到的文档列表。
         * <p>
         * 用于 SSE 等流式传输场景：{@link #tokenStream} 提供大模型生成的 token 流，
         * {@link #documents} 用于在流式传输结束后组装引用来源。
         * </p>
         *
         * @param tokenStream 大模型生成的 token 流，每个元素为一个文本片段
         * @param documents   检索到的文档列表，用于后续组装引用来源
         */
        public record StreamContext(Flux<String> tokenStream,
                                    List<Document> documents,
                                    EvidenceLevel evidenceLevel,
                                    // 流结束后由 QaService 回填的持久化记录 ID。
                                    java.util.concurrent.atomic.AtomicReference<Long> recordIdRef) {
                public StreamContext(Flux<String> tokenStream, List<Document> documents) {
                        this(tokenStream, documents, null, new java.util.concurrent.atomic.AtomicReference<>());
                }

                /** 获取流完成后持久化生成的 QA 记录 ID。 */
                public Long recordId() {
                        return recordIdRef == null ? null : recordIdRef.get();
                }
        }

        /**
         * 执行流式知识问答流程。
         * <p>
         * 与 {@link #ask(Long, String)} 流程一致：
         * 检索证据 → 若无证据则返回错误流 → 构造 Prompt → 调用大模型流式生成回答。
         * 区别在于大模型生成阶段使用流式调用，将回答以 token 流的形式返回。
         * </p>
         * <p>
         * 返回的 {@link StreamContext} 中：<br>
         * {@code tokenStream} — 大模型逐 token 输出的文本流；<br>
         * {@code documents} — 检索到的证据文档，供调用方在流结束后组装引用来源。
         * </p>
         *
         * @param groupId  群组 ID
         * @param question 用户问题
         * @return 流式问答上下文，包含 token 流和检索文档
         */
        public StreamContext askStream(Long groupId, String question) {
                return askStream(groupId, question, null, null);
        }

        /**
         * 执行流式知识问答流程，并在流完成后通过回调返回用量信息。
         *
         * @param groupId       群组 ID
         * @param question      用户问题
         * @param onUsageReady  流完成后回调用量信息（可能为 null）
         * @return 流式问答上下文，包含 token 流和检索文档
         */
        public StreamContext askStream(Long groupId, String question, Consumer<UsageInfo> onUsageReady) {
                return askStream(groupId, question, onUsageReady, null, null);
        }

        /**
         * 执行流式知识问答流程（支持指定模型）。
         *
         * @param groupId       群组 ID
         * @param question      用户问题
         * @param onUsageReady  流完成后回调用量信息（可能为 null）
         * @param model         对话模型 ID（null 使用默认）
         * @return 流式问答上下文，包含 token 流和检索文档
         */
        public StreamContext askStream(Long groupId, String question, Consumer<UsageInfo> onUsageReady, String model) {
                return askStream(groupId, question, onUsageReady, model, null);
        }

        /**
         * 执行流式知识问答流程（支持指定模型与图片）。
         *
         * @param groupId       群组 ID
         * @param question      用户问题
         * @param onUsageReady  流完成后回调用量信息（可能为 null）
         * @param model         对话模型 ID（null 使用默认）
         * @param imageUrls     用户上传的图片地址列表，可为 null
         * @return 流式问答上下文，包含 token 流和检索文档
         */
        public StreamContext askStream(Long groupId, String question, Consumer<UsageInfo> onUsageReady, String model,
                        List<ChatMedia> media) {
                long startNano = System.nanoTime();
                long startMs = System.currentTimeMillis();
                log.info("流式问答请求开始: groupId={}, questionLength={}, imageCount={}", groupId,
                                question != null ? question.length() : 0, media == null ? 0 : media.size());

                if (capabilityGuard.isUnsupportedRequest(question)) {
                        return new StreamContext(
                                        Flux.just(UnsupportedCapabilityGuard.DEFAULT_REPLY),
                                        List.of(),
                                        EvidenceLevel.NONE,
                                        new java.util.concurrent.atomic.AtomicReference<>());
                }

                RetrievedEvidenceBundle evidenceBundle = documentRetriever.retrieveEvidence(groupId, question);
                evidenceBundle = retrievalRelevanceGrader.grade(question, evidenceBundle);
                List<Document> documents = evidenceBundle.documents();
                log.info("流式问答证据检索完成: groupId={}, evidenceCount={}, evidenceLevel={}",
                                groupId, documents.size(), evidenceBundle.evidenceLevel());

                if (documents.isEmpty()) {
                        log.info("流式问答无证据可答: groupId={}, elapsedMs={}",
                                        groupId, (System.nanoTime() - startNano) / 1_000_000);
                        return new StreamContext(
                                        Flux.error(new BusinessException(
                                                        INSUFFICIENT_CODE + ": " + INSUFFICIENT_MESSAGE)),
                                        List.of(),
                                        evidenceBundle.evidenceLevel(),
                                        new java.util.concurrent.atomic.AtomicReference<>());
                }

                boolean multimodal = media != null && !media.isEmpty();
                // 流式场景使用纯文本 System Prompt，覆盖默认的 JSON 输出要求
                Prompt userPrompt = withImages(createUserPrompt(question, evidenceBundle), media);
                // ChatClientRequestSpec.user(...) 不接受 UserMessage，需把"系统提示 + 带图片的用户消息"组装成完整 Prompt 传入
                List<Message> streamInstructions = new ArrayList<>();
                streamInstructions.add(new SystemMessage(agentPromptProvider.getQaStreamingAnchor() + "\n" +
                                "\n" +
                                "【详尽回答原则】\n" +
                                "1. 当用户问“是什么/怎么用/如何实现/详细说明/有哪些字段/怎么配置”等问题时，应提供详尽回答，至少覆盖：定义或概念、关键字段/参数/编号、使用场景或前置条件、注意事项或限制、相关接口或引用。\n" +
                                "2. 引用证据时尽量用证据编号（如 E1、E2）指明来源，便于用户核对。\n" +
                                "\n" +
                                "【格式要求】\n" +
                                "1. 默认用纯文本/Markdown 回答；列举多个文档、要点或条目时，必须使用 Markdown 有序列表，每个条目独占一行，条目之间保留空行。\n" +
                                "2. 涉及业务流程、步骤、判断分支、审批流、状态流转或调用关系时，用文字 + Markdown 有序列表分层描述，步骤用 → 连接，判断分支用「是/否」分行列出，禁止使用 mermaid 图表代码块。\n" +
                                "3. 回答要专业：结论先行、术语准确（HS 编码、Incoterms、AQL、MOQ、GSM、换汇成本等使用行业通行口径），把问题定位到设计/生产/贸易/物流/合规对应环节，在证据允许范围内给出可执行建议。\n" +
                                "4. 如果用户上传了图片，请结合图片内容解读并回答。"));
                streamInstructions.addAll(userPrompt.getInstructions());
                Prompt streamPrompt = new Prompt(streamInstructions, userPrompt.getOptions());

                AtomicReference<UsageInfo> usageRef = new AtomicReference<>();
                AtomicInteger charCount = new AtomicInteger(0);

                // 使用 chatResponse() 获取 Flux<ChatResponse> 以便提取 usage
                // 注意：必须用 qaStreamChatClient（不带 JSON defaultSystem），否则模型会按 system.st 输出裸 JSON
                ChatClient streamClient = chatModelService.isVisionModel(model)
                                ? visionStreamChatClient
                                : qaStreamChatClient;
                var streamCallSpec = streamClient.prompt(streamPrompt)
                                .advisors(advisor -> advisor
                                                .param("groupId", groupId)
                                                .param(
                                                                ReadyChunkDocumentRetriever.PREFETCHED_DOCUMENTS_CONTEXT_KEY,
                                                                documents));
                OpenAiChatOptions streamOpts = chatOptions(model, multimodal);
                if (streamOpts != null) streamCallSpec = streamCallSpec.options(streamOpts);
                Flux<String> tokenFlux = streamCallSpec.stream()
                                .chatResponse()
                                .map(response -> {
                                        Usage usage = response.getMetadata().getUsage();
                                        if (usage != null && usage.getTotalTokens() != null
                                                        && usage.getTotalTokens() > 0) {
                                                usageRef.set(extractUsageInfo(usage, false));
                                        }
                                        String text = null;
                                        if (response.getResult() != null && response.getResult().getOutput() != null) {
                                                text = response.getResult().getOutput().getText();
                                        }
                                        if (text != null) {
                                                charCount.addAndGet(text.length());
                                        }
                                        // 流式首个 chunk 的 content 常为 null，必须返回非 null 否则 FluxMap 抛 NPE 中断整个 SSE 流
                                        return text == null ? "" : text;
                                })
                                .filter(StringUtils::hasText)
                                .doOnComplete(() -> {
                                        long elapsedMs = (System.nanoTime() - startNano) / 1_000_000;
                                        long latencyMs = System.currentTimeMillis() - startMs;
                                        log.info("流式问答请求完成: groupId={}, elapsedMs={}", groupId, elapsedMs);

                                        UsageInfo usage = usageRef.get();
                                        if (usage == null) {
                                                int estimatedCompletion = charCount.get() / 4;
                                                usage = new UsageInfo(0, estimatedCompletion, estimatedCompletion, true,
                                                                latencyMs);
                                        } else {
                                                usage = new UsageInfo(usage.promptTokens(), usage.completionTokens(),
                                                                usage.totalTokens(), usage.estimated(), latencyMs);
                                        }
                                        if (onUsageReady != null) {
                                                onUsageReady.accept(usage);
                                        }
                                })
                                .doOnError(error -> log.error("流式问答异常: groupId={}", groupId, error));

                return new StreamContext(tokenFlux, documents, evidenceBundle.evidenceLevel(),
                                new java.util.concurrent.atomic.AtomicReference<>());
        }

        /**
         * 构造用户提示词，将问题、证据等级和证据指导填充到模板中。
         */
        private Prompt createUserPrompt(String question, RetrievedEvidenceBundle evidenceBundle) {
                EvidenceLevel evidenceLevel = evidenceBundle.evidenceLevel() == null
                                ? EvidenceLevel.NONE
                                : evidenceBundle.evidenceLevel();
                return qaUserPromptTemplate.create(Map.of(
                                "question", question,
                                "evidenceLevel", evidenceLevel.name(),
                                "evidenceGuidance", evidenceBundle.evidenceGuidance(),
                                "agentUserAccuracyRequirements", agentPromptProvider.getQaUserAccuracyRequirements()));
        }
}
