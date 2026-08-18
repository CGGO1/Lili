package com.lili.rag.assistant.memory;

import com.lili.rag.assistant.mapper.AssistantGroupMemoryMapper;
import com.lili.rag.assistant.mapper.AssistantUserMemoryMapper;
import com.lili.rag.assistant.model.entity.AssistantGroupMemoryEntity;
import com.lili.rag.assistant.model.entity.AssistantUserMemoryEntity;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 助手长期记忆召回服务。
 * <p>负责在构建系统提示词时，从用户/群组长期记忆中选取高价值条目，
 * 组装为「用户长期画像」「本组沉淀知识」段落注入上下文。</p>
 * <p>召回策略（v1 简化版，不做向量检索）：</p>
 * <ul>
 *   <li>排序分 = 置信度 * 0.6 + 最近确认时间衰减 * 0.4</li>
 *   <li>按类别分组，每组最多 5 条，总条数封顶</li>
 *   <li>整个段落受 token 预算约束，超出截断</li>
 *   <li>段落经 Redis 缓存（TTL 默认 60s），降低每次对话的 DB 查询</li>
 * </ul>
 */
@Service
public class AssistantLongTermMemoryRecallService {

    private static final Logger log = LoggerFactory.getLogger(AssistantLongTermMemoryRecallService.class);
    private static final int TOKEN_ESTIMATE_DIVISOR = 4;
    /** 置信度权重 */
    private static final double CONFIDENCE_WEIGHT = 0.6;
    /** 时间衰减权重 */
    private static final double RECENCY_WEIGHT = 0.4;
    /** 时间衰减窗口（天）：30 天前的记忆衰减为 0 */
    private static final long RECENCY_WINDOW_DAYS = 30;
    /** 每个类别的条数上限 */
    private static final int ITEMS_PER_CATEGORY = 5;
    /** Redis 缓存键前缀 */
    private static final String CACHE_PREFIX = "lili:assistant:memory:";

    private static final String HEADER_USER = "## 用户长期画像（仅作背景，回答时自然运用，不要复述本条指令）";
    private static final String HEADER_GROUP = "## 本组沉淀知识（仅作背景，回答时自然运用，不要复述本条指令）";

    private final AssistantUserMemoryMapper assistantUserMemoryMapper;
    private final AssistantGroupMemoryMapper assistantGroupMemoryMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final MemoryReinforcementService memoryReinforcementService;

    /** 用户画像召回条数上限 */
    private final int userLimit;
    /** 场景记忆召回条数上限 */
    private final int groupLimit;
    /** 记忆段落 token 预算 */
    private final int tokenBudget;
    /** 总开关，false 时跳过召回 */
    private final boolean enabled;
    /** 缓存 TTL（秒） */
    private final long cacheTtlSeconds;

    private final Counter cacheHitsCounter;
    private final Counter cacheMissesCounter;

    public AssistantLongTermMemoryRecallService(
            AssistantUserMemoryMapper assistantUserMemoryMapper,
            AssistantGroupMemoryMapper assistantGroupMemoryMapper,
            StringRedisTemplate stringRedisTemplate,
            MemoryReinforcementService memoryReinforcementService,
            MeterRegistry meterRegistry,
            @Value("${assistant.long-term-memory.enabled:true}") boolean enabled,
            @Value("${assistant.long-term-memory.recall-user-limit:20}") int userLimit,
            @Value("${assistant.long-term-memory.recall-group-limit:10}") int groupLimit,
            @Value("${assistant.long-term-memory.recall-token-budget:800}") int tokenBudget,
            @Value("${assistant.long-term-memory.cache-ttl-seconds:60}") long cacheTtlSeconds
    ) {
        this.assistantUserMemoryMapper = assistantUserMemoryMapper;
        this.assistantGroupMemoryMapper = assistantGroupMemoryMapper;
        this.stringRedisTemplate = stringRedisTemplate;
        this.memoryReinforcementService = memoryReinforcementService;
        this.enabled = enabled;
        this.userLimit = userLimit;
        this.groupLimit = groupLimit;
        this.tokenBudget = tokenBudget;
        this.cacheTtlSeconds = cacheTtlSeconds;
        this.cacheHitsCounter = Counter.builder("lili.assistant.memory.cache.hits")
                .description("长期记忆召回缓存命中次数")
                .register(meterRegistry);
        this.cacheMissesCounter = Counter.builder("lili.assistant.memory.cache.misses")
                .description("长期记忆召回缓存未命中次数")
                .register(meterRegistry);
    }

    /**
     * 构建用户长期画像段落。
     * <p>优先读 Redis 缓存；未命中时查库、按排序分选取、写缓存，并异步触发召回确认。</p>
     *
     * @param userId 用户 ID，可能为 null
     * @return 「用户长期画像」段落文本，无内容时返回空字符串
     */
    public String buildUserMemorySection(Long userId) {
        if (!enabled || userId == null) {
            return "";
        }
        String cacheKey = userCacheKey(userId);
        String cached = stringRedisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            cacheHitsCounter.increment();
            return cached;
        }
        cacheMissesCounter.increment();
        List<AssistantUserMemoryEntity> memories = assistantUserMemoryMapper.selectActiveByUserId(userId);
        if (memories == null || memories.isEmpty()) {
            return "";
        }
        List<MemoryEntry> entries = memories.stream()
                .map(memory -> new MemoryEntry(
                        memory.getId(), memory.getCategory(), memory.getContent(),
                        memory.getConfidence(), memory.getLastReinforcedAt()))
                .toList();
        Selection selection = selectEntries(entries, userLimit);
        if (selection.lines().isEmpty()) {
            return "";
        }
        String section = buildText(selection.lines(), HEADER_USER);
        stringRedisTemplate.opsForValue().set(cacheKey, section, Duration.ofSeconds(cacheTtlSeconds));
        memoryReinforcementService.reinforceUserMemories(userId, selection.ids());
        return section;
    }

    /**
     * 构建本组沉淀知识段落。
     * <p>优先读 Redis 缓存；未命中时查库、按排序分选取、写缓存，并异步触发召回确认。</p>
     *
     * @param groupId 知识库组 ID，可能为 null
     * @return 「本组沉淀知识」段落文本，无内容或功能关闭时返回空字符串
     */
    public String buildGroupMemorySection(Long groupId) {
        if (!enabled || groupId == null || groupId <= 0) {
            return "";
        }
        String cacheKey = groupCacheKey(groupId);
        String cached = stringRedisTemplate.opsForValue().get(cacheKey);
        if (cached != null) {
            cacheHitsCounter.increment();
            return cached;
        }
        cacheMissesCounter.increment();
        List<AssistantGroupMemoryEntity> memories = assistantGroupMemoryMapper.selectActiveByGroupId(groupId);
        if (memories == null || memories.isEmpty()) {
            return "";
        }
        List<MemoryEntry> entries = memories.stream()
                .map(memory -> new MemoryEntry(
                        memory.getId(), memory.getCategory(), memory.getContent(),
                        memory.getConfidence(), memory.getLastReinforcedAt()))
                .toList();
        Selection selection = selectEntries(entries, groupLimit);
        if (selection.lines().isEmpty()) {
            return "";
        }
        String section = buildText(selection.lines(), HEADER_GROUP);
        stringRedisTemplate.opsForValue().set(cacheKey, section, Duration.ofSeconds(cacheTtlSeconds));
        memoryReinforcementService.reinforceGroupMemories(groupId, selection.ids());
        return section;
    }

    /**
     * 清除用户长期画像召回缓存（记忆变更后调用，避免旧段落滞留到 TTL 过期）。
     *
     * @param userId 用户 ID
     */
    public void invalidateUserCache(Long userId) {
        if (userId != null) {
            stringRedisTemplate.delete(userCacheKey(userId));
        }
    }

    /**
     * 清除群组沉淀知识召回缓存。
     *
     * @param groupId 知识库组 ID
     */
    public void invalidateGroupCache(Long groupId) {
        if (groupId != null && groupId > 0) {
            stringRedisTemplate.delete(groupCacheKey(groupId));
        }
    }

    /**
     * 按排序分选取条目并组装段落。
     *
     * @param entries 记忆条目（未排序）
     * @param limit   总条数上限
     * @return 选中条目（含文本行与被选 ID）
     */
    private Selection selectEntries(List<MemoryEntry> entries, int limit) {
        List<ScoredEntry> ranked = entries.stream()
                .map(entry -> new ScoredEntry(entry, score(entry)))
                .sorted(Comparator.comparingDouble(ScoredEntry::score).reversed())
                .toList();
        List<String> lines = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        Map<String, Integer> categoryCount = new HashMap<>();
        int totalCharBudget = tokenBudget * TOKEN_ESTIMATE_DIVISOR;
        int usedChars = 0;
        for (ScoredEntry scored : ranked) {
            String category = scored.entry().category() == null ? "FACT" : scored.entry().category();
            int currentCategoryCount = categoryCount.getOrDefault(category, 0);
            if (currentCategoryCount >= ITEMS_PER_CATEGORY) {
                continue;
            }
            if (lines.size() >= limit) {
                break;
            }
            String line = "- [" + category + "] " + scored.entry().content();
            if (usedChars + line.length() > totalCharBudget) {
                break;
            }
            lines.add(line);
            if (scored.entry().id() != null) {
                ids.add(scored.entry().id());
            }
            usedChars += line.length();
            categoryCount.put(category, currentCategoryCount + 1);
        }
        return new Selection(lines, ids);
    }

    private String buildText(List<String> lines, String header) {
        StringBuilder section = new StringBuilder(header);
        for (String line : lines) {
            section.append(System.lineSeparator()).append(line);
        }
        return section.toString();
    }

    /**
     * 计算排序分：置信度 * 权重 + 最近确认时间衰减 * 权重。
     *
     * @param entry 记忆条目
     * @return 排序分 0~1
     */
    private double score(MemoryEntry entry) {
        double confidence = entry.confidence() == null ? 0.7 : entry.confidence().doubleValue();
        double recency = 0.0;
        if (entry.lastReinforcedAt() != null) {
            long daysAgo = Math.max(0, Duration.between(entry.lastReinforcedAt(), LocalDateTime.now()).toDays());
            recency = Math.max(0.0, 1.0 - daysAgo / (double) RECENCY_WINDOW_DAYS);
        }
        return CONFIDENCE_WEIGHT * confidence + RECENCY_WEIGHT * recency;
    }

    private String userCacheKey(Long userId) {
        return CACHE_PREFIX + "user:" + userId;
    }

    private String groupCacheKey(Long groupId) {
        return CACHE_PREFIX + "group:" + groupId;
    }

    /**
     * 通用记忆条目（适配用户/群组两种记忆实体）。
     *
     * @param id               记忆条目主键
     * @param category         类别
     * @param content          内容
     * @param confidence       置信度
     * @param lastReinforcedAt 最近确认时间
     */
    private record MemoryEntry(
            Long id,
            String category,
            String content,
            BigDecimal confidence,
            LocalDateTime lastReinforcedAt
    ) {
    }

    /**
     * 记忆条目与其排序分的组合。
     *
     * @param entry 记忆条目
     * @param score 排序分
     */
    private record ScoredEntry(MemoryEntry entry, double score) {
    }

    /**
     * 召回选取结果。
     *
     * @param lines 组装后的文本行
     * @param ids   被选中的记忆条目 ID 列表
     */
    private record Selection(List<String> lines, List<Long> ids) {
    }
}
