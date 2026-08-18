package com.lili.rag.assistant.memory;

import com.lili.rag.assistant.mapper.AssistantGroupMemoryMapper;
import com.lili.rag.assistant.mapper.AssistantMessageMapper;
import com.lili.rag.assistant.mapper.AssistantSessionContextMapper;
import com.lili.rag.assistant.mapper.AssistantSessionMapper;
import com.lili.rag.assistant.mapper.AssistantUserMemoryMapper;
import com.lili.rag.assistant.model.entity.AssistantGroupMemoryEntity;
import com.lili.rag.assistant.model.entity.AssistantMessageEntity;
import com.lili.rag.assistant.model.entity.AssistantSessionContextEntity;
import com.lili.rag.assistant.model.entity.AssistantSessionEntity;
import com.lili.rag.assistant.model.entity.AssistantUserMemoryEntity;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 助手长期记忆提取服务。
 * <p>负责从会话增量消息中提取 L3 用户画像（跨会话复用的稳定事实/偏好/约束），
 * 提取过程异步执行，失败静默降级，不影响消息主链路。</p>
 * <p>核心逻辑：</p>
 * <ul>
 *   <li>按会话上下文记录的消息范围计算增量消息，达到阈值才触发</li>
 *   <li>调用 LLM 按 {@code long-term-memory-extract.st} 模板提取结构化 JSON 条目</li>
 *   <li>逐条校验后通过 {@code (user_id, content)} 唯一键幂等写入</li>
 * </ul>
 */
@Service
public class AssistantLongTermMemoryExtractor {

    private static final Logger log = LoggerFactory.getLogger(AssistantLongTermMemoryExtractor.class);
    /** LLM 提取单次读取的增量消息窗口上限，防止输入过长 */
    private static final int MESSAGE_WINDOW_LIMIT = 20;
    /** category 白名单 */
    private static final Set<String> CATEGORY_WHITELIST = Set.of("FACT", "PREFERENCE", "CONSTRAINT", "WORK_CONTEXT");
    /** 估算 token 的字符除数，与短期记忆估算口径一致 */
    private static final int TOKEN_ESTIMATE_DIVISOR = 4;

    private final AssistantSessionMapper assistantSessionMapper;
    private final AssistantMessageMapper assistantMessageMapper;
    private final AssistantSessionContextMapper assistantSessionContextMapper;
    private final AssistantUserMemoryMapper assistantUserMemoryMapper;
    private final AssistantGroupMemoryMapper assistantGroupMemoryMapper;
    private final AssistantLongTermMemoryRecallService assistantLongTermMemoryRecallService;
    private final ChatClient chatClient;
    private final PromptTemplate extractPromptTemplate;
    private final ObjectMapper objectMapper;

    /** 提取成功次数 */
    private final Counter extractSuccessCounter;
    /** 提取失败次数 */
    private final Counter extractFailureCounter;
    /** 提取耗时 */
    private final Timer extractDurationTimer;
    private final MeterRegistry meterRegistry;

    /** 总开关，false 时提取与召回全部跳过 */
    private final boolean enabled;
    /** 每累计 N 条新消息提取一次 */
    private final int messageTrigger;
    /** 或新增 token 达阈值触发提取 */
    private final int tokenTrigger;
    /** 单次最多沉淀条数 */
    private final int maxItems;
    /** 单条 content 长度上限 */
    private final int itemMaxLength;

    public AssistantLongTermMemoryExtractor(
            AssistantSessionMapper assistantSessionMapper,
            AssistantMessageMapper assistantMessageMapper,
            AssistantSessionContextMapper assistantSessionContextMapper,
            AssistantUserMemoryMapper assistantUserMemoryMapper,
            AssistantGroupMemoryMapper assistantGroupMemoryMapper,
            AssistantLongTermMemoryRecallService assistantLongTermMemoryRecallService,
            ChatClient.Builder chatClientBuilder,
            @Qualifier("assistantLongTermMemoryExtractPromptTemplate") PromptTemplate extractPromptTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            @Value("${assistant.long-term-memory.enabled:true}") boolean enabled,
            @Value("${assistant.long-term-memory.extract-message-trigger:6}") int messageTrigger,
            @Value("${assistant.long-term-memory.extract-token-trigger:2000}") int tokenTrigger,
            @Value("${assistant.long-term-memory.extract-max-items:5}") int maxItems,
            @Value("${assistant.long-term-memory.item-max-length:200}") int itemMaxLength
    ) {
        this.assistantSessionMapper = assistantSessionMapper;
        this.assistantMessageMapper = assistantMessageMapper;
        this.assistantSessionContextMapper = assistantSessionContextMapper;
        this.assistantUserMemoryMapper = assistantUserMemoryMapper;
        this.assistantGroupMemoryMapper = assistantGroupMemoryMapper;
        this.assistantLongTermMemoryRecallService = assistantLongTermMemoryRecallService;
        this.chatClient = chatClientBuilder.build();
        this.extractPromptTemplate = extractPromptTemplate;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.extractSuccessCounter = Counter.builder("lili.assistant.memory.extract.success")
                .description("长期记忆提取成功次数")
                .register(meterRegistry);
        this.extractFailureCounter = Counter.builder("lili.assistant.memory.extract.failure")
                .description("长期记忆提取失败次数")
                .register(meterRegistry);
        this.extractDurationTimer = Timer.builder("lili.assistant.memory.extract.duration")
                .description("长期记忆提取耗时")
                .register(meterRegistry);
        this.enabled = enabled;
        this.messageTrigger = messageTrigger;
        this.tokenTrigger = tokenTrigger;
        this.maxItems = maxItems;
        this.itemMaxLength = itemMaxLength;
    }

    /**
     * 异步触发长期记忆提取（挂载在助手消息持久化后）。
     * <p>任何异常都被吞掉并降级为 WARN，不向上传播，确保不影响主链路。</p>
     *
     * @param sessionId 会话 ID
     * @param groupId   知识库组 ID，可能为 null
     */
    @Async("assistantMemoryExecutor")
    public void extractIfDue(Long sessionId, Long groupId) {
        if (!enabled || sessionId == null || sessionId <= 0) {
            return;
        }
        Timer.Sample sample = Timer.start(meterRegistry);
        try {
            AssistantSessionEntity session = assistantSessionMapper.selectById(sessionId);
            if (session == null || session.getUserId() == null) {
                return;
            }
            List<AssistantMessageEntity> newMessages = loadIncrementalMessages(sessionId);
            if (!shouldExtract(newMessages)) {
                return;
            }
            List<AssistantMessageEntity> window = takeLast(newMessages, MESSAGE_WINDOW_LIMIT);
            // 按作用域分流：带群组的会话沉淀为 L2 场景记忆（组内共享），否则沉淀为 L3 用户画像
            boolean groupScoped = groupId != null && groupId > 0;
            if (groupScoped) {
                List<AssistantGroupMemoryEntity> existing =
                        assistantGroupMemoryMapper.selectActiveByGroupId(groupId);
                List<MemoryCandidate> candidates = extractCandidates(
                        session.getUserId(), groupId, window,
                        existing.stream().map(AssistantGroupMemoryEntity::getContent).toList());
                persistGroupCandidates(groupId, sessionId, candidates);
            } else {
                List<AssistantUserMemoryEntity> existing =
                        assistantUserMemoryMapper.selectActiveByUserId(session.getUserId());
                List<MemoryCandidate> candidates = extractCandidates(
                        session.getUserId(), null, window,
                        existing.stream().map(AssistantUserMemoryEntity::getContent).toList());
                persistUserCandidates(session.getUserId(), sessionId, candidates);
            }
            // 推进长期记忆独立游标，避免同一批增量消息被重复提取（与短期记忆范围解耦）
            assistantSessionContextMapper.updateLongTermMemoryRange(sessionId, window.getLast().getId());
            // 新沉淀的记忆应立即在下一轮召回中生效，主动失效对应缓存段落
            if (groupScoped) {
                assistantLongTermMemoryRecallService.invalidateGroupCache(groupId);
            } else {
                assistantLongTermMemoryRecallService.invalidateUserCache(session.getUserId());
            }
            sample.stop(extractDurationTimer);
            extractSuccessCounter.increment();
            if (log.isDebugEnabled()) {
                log.debug("长期记忆提取完成. userId={}, sessionId={}, groupId={}, scope={}",
                        session.getUserId(), sessionId, groupId, groupScoped ? "GROUP" : "USER");
            }
        } catch (Exception exception) {
            // 提取是增值能力，失败静默降级，不影响消息主链路
            sample.stop(extractDurationTimer);
            extractFailureCounter.increment();
            log.warn("长期记忆提取失败（静默降级）. sessionId={}", sessionId, exception);
        }
    }

    /**
     * 加载从长期记忆游标之后的增量消息。
     * <p>使用 {@code assistant_session_contexts.long_term_memory_range_end_message_id}
     * 作为独立边界，与短期记忆的压缩范围解耦，确保提取节奏只受自身阈值控制。</p>
     *
     * @param sessionId 会话 ID
     * @return 按时间升序的增量消息列表
     */
    List<AssistantMessageEntity> loadIncrementalMessages(Long sessionId) {
        List<AssistantMessageEntity> allMessages = assistantMessageMapper.selectBySessionIdOrderByCreatedAt(sessionId);
        AssistantSessionContextEntity context = assistantSessionContextMapper.selectBySessionId(sessionId);
        long lastExtractedMessageId = context == null || context.getLongTermMemoryRangeEndMessageId() == null
                ? 0L
                : context.getLongTermMemoryRangeEndMessageId();
        return allMessages.stream()
                .filter(message -> message.getId() != null && message.getId() > lastExtractedMessageId)
                .toList();
    }

    /**
     * 判断是否达到提取阈值（新增消息数或估算 token 数）。
     *
     * @param newMessages 增量消息列表
     * @return 达到阈值返回 {@code true}
     */
    boolean shouldExtract(List<AssistantMessageEntity> newMessages) {
        if (newMessages == null || newMessages.isEmpty()) {
            return false;
        }
        int estimatedTokens = estimateTokens(newMessages);
        return newMessages.size() >= messageTrigger || estimatedTokens >= tokenTrigger;
    }

    /**
     * 估算消息列表的 token 数（字符数 / 固定除数）。
     *
     * @param messages 消息实体列表
     * @return 估算 token 数
     */
    int estimateTokens(List<AssistantMessageEntity> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int totalChars = messages.stream()
                .map(AssistantMessageEntity::getContent)
                .filter(content -> content != null && !content.isBlank())
                .mapToInt(String::length)
                .sum();
        return Math.max(1, totalChars / TOKEN_ESTIMATE_DIVISOR);
    }

    /**
     * 调用 LLM 从增量消息中提取长期记忆候选条目。
     *
     * @param userId      用户 ID（作为提示词中的归属标识）
     * @param groupId     知识库组 ID，可能为 null
     * @param messages    增量消息窗口
     * @param existingContents 已有记忆内容列表（用于提示 LLM 跳过重复内容）
     * @return 解析后的记忆候选列表，解析失败返回空列表
     */
    private List<MemoryCandidate> extractCandidates(
            Long userId,
            Long groupId,
            List<AssistantMessageEntity> messages,
            List<String> existingContents
    ) {
        String response = chatClient.prompt(extractPromptTemplate.create(Map.of(
                "userId", userId,
                "groupId", groupId == null ? "NONE" : String.valueOf(groupId),
                "messages", formatMessages(messages),
                "existingMemories", formatExistingMemories(existingContents)
        ))).call().content();
        return parseCandidates(response);
    }

    /**
     * 解析 LLM 返回的 JSON 数组。容忍 Markdown 代码块包裹和前后噪声。
     *
     * @param response LLM 返回文本
     * @return 候选条目列表，解析失败返回空列表
     */
    private List<MemoryCandidate> parseCandidates(String response) {
        if (response == null || response.isBlank()) {
            return List.of();
        }
        String json = response.replaceAll("(?s)```(?:json)?\\s*|```", "").trim();
        int start = json.indexOf('[');
        int end = json.lastIndexOf(']');
        if (start < 0 || end <= start) {
            log.warn("长期记忆提取返回格式异常，无法解析为 JSON 数组: {}", truncate(response, 200));
            return List.of();
        }
        try {
            List<MemoryCandidate> candidates = objectMapper.readValue(
                    json.substring(start, end + 1),
                    new TypeReference<>() {
                    }
            );
            return candidates == null ? List.of() : candidates;
        } catch (Exception exception) {
            log.warn("长期记忆提取返回 JSON 解析失败（静默降级）: {}", truncate(response, 200), exception);
            return List.of();
        }
    }

    /**
     * 校验并幂等写入用户长期记忆候选条目。
     *
     * @param userId     用户 ID
     * @param sessionId  来源会话 ID
     * @param candidates 候选条目列表
     */
    private void persistUserCandidates(Long userId, Long sessionId, List<MemoryCandidate> candidates) {
        LocalDateTime now = LocalDateTime.now();
        int persisted = 0;
        for (MemoryCandidate candidate : candidates) {
            if (persisted >= maxItems) {
                break;
            }
            if (candidate == null || candidate.content() == null || candidate.content().isBlank()) {
                continue;
            }
            String category = normalizeCategory(candidate.category());
            String content = normalizeContent(candidate.content());
            if (category == null || content == null) {
                continue;
            }
            AssistantUserMemoryEntity entity = new AssistantUserMemoryEntity();
            entity.setUserId(userId);
            entity.setCategory(category);
            entity.setContent(content);
            entity.setConfidence(clampConfidence(candidate.confidence()));
            entity.setSourceSessionId(sessionId);
            entity.setLastReinforcedAt(now);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            entity.setDeleted(false);
            assistantUserMemoryMapper.upsertOnConflict(entity);
            persisted++;
        }
    }

    /**
     * 校验并幂等写入群组长期记忆候选条目。
     *
     * @param groupId    知识库组 ID
     * @param sessionId  来源会话 ID
     * @param candidates 候选条目列表
     */
    private void persistGroupCandidates(Long groupId, Long sessionId, List<MemoryCandidate> candidates) {
        LocalDateTime now = LocalDateTime.now();
        int persisted = 0;
        for (MemoryCandidate candidate : candidates) {
            if (persisted >= maxItems) {
                break;
            }
            if (candidate == null || candidate.content() == null || candidate.content().isBlank()) {
                continue;
            }
            String category = normalizeCategory(candidate.category());
            String content = normalizeContent(candidate.content());
            if (category == null || content == null) {
                continue;
            }
            AssistantGroupMemoryEntity entity = new AssistantGroupMemoryEntity();
            entity.setGroupId(groupId);
            entity.setCategory(category);
            entity.setContent(content);
            entity.setConfidence(clampConfidence(candidate.confidence()));
            entity.setSourceSessionId(sessionId);
            entity.setLastReinforcedAt(now);
            entity.setCreatedAt(now);
            entity.setUpdatedAt(now);
            entity.setDeleted(false);
            assistantGroupMemoryMapper.upsertOnConflict(entity);
            persisted++;
        }
    }

    private String normalizeCategory(String category) {
        if (category == null) {
            return null;
        }
        String normalized = category.trim().toUpperCase();
        return CATEGORY_WHITELIST.contains(normalized) ? normalized : null;
    }

    private String normalizeContent(String content) {
        String normalized = content.replace("\r\n", "\n").trim();
        if (normalized.isEmpty()) {
            return null;
        }
        // 敏感信息脱敏：手机号/邮箱/证件号不落库，仅以占位符沉淀
        normalized = normalized
                .replaceAll("1[3-9]\\d{9}", "[手机号]")
                .replaceAll("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+", "[邮箱]")
                .replaceAll("\\d{17}[\\dXx]", "[证件号]");
        if (normalized.isBlank()) {
            return null;
        }
        if (normalized.length() > itemMaxLength) {
            normalized = normalized.substring(0, itemMaxLength);
        }
        return normalized;
    }

    private BigDecimal clampConfidence(Double confidence) {
        if (confidence == null) {
            return new BigDecimal("0.70");
        }
        double clamped = Math.max(0.0, Math.min(1.0, confidence));
        return BigDecimal.valueOf(clamped).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    private List<AssistantMessageEntity> takeLast(List<AssistantMessageEntity> messages, int limit) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        int fromIndex = Math.max(0, messages.size() - limit);
        return new ArrayList<>(messages.subList(fromIndex, messages.size()));
    }

    private String formatMessages(List<AssistantMessageEntity> messages) {
        if (messages == null || messages.isEmpty()) {
            return "NONE";
        }
        StringBuilder builder = new StringBuilder();
        for (AssistantMessageEntity message : messages) {
            if (message == null || message.getContent() == null || message.getContent().isBlank()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(System.lineSeparator());
            }
            builder.append('[')
                    .append(message.getRole() == null ? "UNKNOWN" : message.getRole())
                    .append("] ")
                    .append(message.getContent());
        }
        return builder.isEmpty() ? "NONE" : builder.toString();
    }

    private String formatExistingMemories(List<String> contents) {
        if (contents == null || contents.isEmpty()) {
            return "NONE";
        }
        StringBuilder builder = new StringBuilder();
        for (String content : contents) {
            if (content == null || content.isBlank()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(System.lineSeparator());
            }
            builder.append("- ").append(content.trim());
        }
        return builder.isEmpty() ? "NONE" : builder.toString();
    }

    private String truncate(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength) + "...";
    }

    /**
     * LLM 提取的原始记忆候选条目。
     *
     * @param category   类别
     * @param content    内容
     * @param confidence 置信度 0~1
     */
    public record MemoryCandidate(String category, String content, Double confidence) {
    }
}
