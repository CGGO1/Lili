package com.lili.rag.common.cache;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * 检索结果缓存服务（基于 Redis）。
 * <p>
 * 用于缓存混合检索结果，降低对 Milvus + ES + 重排序链路的重复压力。
 * 所有操作均带异常兜底：Redis 未配置 / 不可用 / 序列化失败时静默降级（返回空 / 不写入），
 * 绝不影响检索主链路可用性。
 * </p>
 */
@Component
@Slf4j
public class RetrievalCacheService {

    /** Redis 模板，缺省（Redis 未启用）时为 null，此时缓存自动失效 */
    @Autowired(required = false)
    private RedisTemplate<String, Object> redisTemplate;

    /**
     * 读取缓存对象。
     *
     * @param key  缓存键
     * @param type 期望类型
     * @param <T>  类型参数
     * @return 缓存值（不存在 / 失败时为 empty）
     */
    @SuppressWarnings("unchecked")
    public <T> Optional<T> get(String key, Class<T> type) {
        if (redisTemplate == null) {
            return Optional.empty();
        }
        try {
            Object value = redisTemplate.opsForValue().get(key);
            if (type.isInstance(value)) {
                return Optional.of((T) value);
            }
            return Optional.empty();
        } catch (RuntimeException exception) {
            log.warn("检索缓存读取失败，降级不命中: key={}, reason={}", key, exception.getMessage());
            return Optional.empty();
        }
    }

    /**
     * 写入缓存对象（带 TTL）。
     *
     * @param key  缓存键
     * @param value 缓存值
     * @param ttl  过期时间
     */
    public void put(String key, Object value, Duration ttl) {
        if (redisTemplate == null || value == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(key, value, ttl);
        } catch (RuntimeException exception) {
            log.warn("检索缓存写入失败，降级忽略: key={}, reason={}", key, exception.getMessage());
        }
    }

    /**
     * 删除缓存键。
     *
     * @param key 缓存键
     */
    public void evict(String key) {
        if (redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.delete(key);
        } catch (RuntimeException exception) {
            log.warn("检索缓存删除失败，忽略: key={}, reason={}", key, exception.getMessage());
        }
    }
}
