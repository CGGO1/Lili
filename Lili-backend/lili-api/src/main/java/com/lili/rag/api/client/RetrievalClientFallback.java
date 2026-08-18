package com.lili.rag.api.client;

import com.lili.rag.api.dto.EvidenceBundleDTO;
import com.lili.rag.api.dto.RetrievalRequestDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

/**
 * {@link RetrievalClient} 的降级实现：返回空证据束。
 * <p>
 * 空证据会驱动上层提示词进入「拒答」分支，这正是我们想要的：
 * 检索挂掉时宁可回答「暂时查不到」，也不能让模型脱离知识库自由发挥。
 * </p>
 */
@Slf4j
@Component
public class RetrievalClientFallback implements FallbackFactory<RetrievalClient> {

    @Override
    public RetrievalClient create(Throwable cause) {
        log.error("retrieval-service 调用失败，本次问答降级为无证据拒答: {}", cause.toString());
        return request -> EvidenceBundleDTO.empty();
    }
}
