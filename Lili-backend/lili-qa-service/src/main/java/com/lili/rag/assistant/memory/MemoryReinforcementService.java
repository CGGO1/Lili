package com.lili.rag.assistant.memory;

import com.lili.rag.assistant.mapper.AssistantGroupMemoryMapper;
import com.lili.rag.assistant.mapper.AssistantUserMemoryMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * 长期记忆召回确认服务。
 * <p>每次记忆段落注入上下文后，异步刷新被注入条目的 {@code last_reinforced_at}，
 * 作为"被反复验证的记忆置信度上升"的强化信号。</p>
 * <p>通过 Redis SETNX 按 5 分钟窗口节流：同一用户/群组 5 分钟内只刷新一次，
 * 避免高频对话时频繁写库。</p>
 */
@Service
public class MemoryReinforcementService {

    private static final Logger log = LoggerFactory.getLogger(MemoryReinforcementService.class);
    private static final Duration REINFORCE_WINDOW = Duration.ofMinutes(5);
    private static final String REINFORCE_KEY_PREFIX = "lili:assistant:memory:reinforce:";

    private final AssistantUserMemoryMapper assistantUserMemoryMapper;
    private final AssistantGroupMemoryMapper assistantGroupMemoryMapper;
    private final StringRedisTemplate stringRedisTemplate;

    public MemoryReinforcementService(
            AssistantUserMemoryMapper assistantUserMemoryMapper,
            AssistantGroupMemoryMapper assistantGroupMemoryMapper,
            StringRedisTemplate stringRedisTemplate
    ) {
        this.assistantUserMemoryMapper = assistantUserMemoryMapper;
        this.assistantGroupMemoryMapper = assistantGroupMemoryMapper;
        this.stringRedisTemplate = stringRedisTemplate;
    }

    /**
     * 异步刷新用户长期记忆条目的最近确认时间。
     *
     * @param userId 用户 ID
     * @param ids    本次被注入的记忆条目 ID 列表
     */
    @Async("assistantMemoryExecutor")
    public void reinforceUserMemories(Long userId, List<Long> ids) {
        if (userId == null || ids == null || ids.isEmpty()) {
            return;
        }
        if (!acquireWindow("user:" + userId)) {
            return;
        }
        int affected = assistantUserMemoryMapper.reinforceByIds(ids);
        if (log.isDebugEnabled()) {
            log.debug("用户长期记忆召回确认刷新完成. userId={}, items={}", userId, affected);
        }
    }

    /**
     * 异步刷新群组长期记忆条目的最近确认时间。
     *
     * @param groupId 知识库组 ID
     * @param ids     本次被注入的记忆条目 ID 列表
     */
    @Async("assistantMemoryExecutor")
    public void reinforceGroupMemories(Long groupId, List<Long> ids) {
        if (groupId == null || ids == null || ids.isEmpty()) {
            return;
        }
        if (!acquireWindow("group:" + groupId)) {
            return;
        }
        int affected = assistantGroupMemoryMapper.reinforceByIds(ids);
        if (log.isDebugEnabled()) {
            log.debug("群组长期记忆召回确认刷新完成. groupId={}, items={}", groupId, affected);
        }
    }

    /**
     * 通过 Redis SETNX 获取节流窗口，仅首次调用返回 {@code true}。
     *
     * @param scope 窗口作用域标识（user:{id} / group:{id}）
     * @return 获取到窗口返回 {@code true}，窗口内重复调用返回 {@code false}
     */
    private boolean acquireWindow(String scope) {
        String key = REINFORCE_KEY_PREFIX + scope;
        Boolean acquired = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", REINFORCE_WINDOW);
        return Boolean.TRUE.equals(acquired);
    }
}
