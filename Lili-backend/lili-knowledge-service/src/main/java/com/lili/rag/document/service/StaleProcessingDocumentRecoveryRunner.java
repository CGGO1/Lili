package com.lili.rag.document.service;

import com.lili.rag.common.enums.DocumentStatus;
import com.lili.rag.document.mapper.DocumentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 回收遗留在"处理中"各阶段的文档。
 *
 * <p>当服务异常中断、或摄入消息丢失/消费失败时，正在处理的文档会长时间停留在
 * PROCESSING（及其细分阶段 PARSING / CHUNKING / VECTORIZING），导致前端永远显示"处理中"。
 * 本组件在 Spring 启动完成后立即执行一次，并 thereafter 每 5 分钟周期执行，
 * 将超时仍处于处理中的文档标记为 FAILED，用户可通过重试功能重新触发处理。</p>
 *
 * <p>通过配置项 {@code document.ingestion.processing-timeout-minutes}（默认 30 分钟）
 * 控制将多长时间的"处理中"文档视为"遗留"。</p>
 *
 * @author Lili-RAG Team
 * @since 1.0.0
 */
@Component
@Slf4j
public class StaleProcessingDocumentRecoveryRunner implements ApplicationRunner {

    /** 默认失败原因：服务中断或处理超时导致未完成 */
    private static final String DEFAULT_FAILURE_REASON = "文档处理任务因服务中断或处理超时未完成，请重试。";

    /** 所有被视为"处理中"的状态（含细分阶段），任一超时都回收为 FAILED */
    private static final List<String> PROCESSING_STATUSES = List.of(
            DocumentStatus.PROCESSING.name(),
            DocumentStatus.PARSING.name(),
            DocumentStatus.CHUNKING.name(),
            DocumentStatus.VECTORIZING.name()
    );

    /** 文档数据访问 */
    private final DocumentMapper documentMapper;

    /** 遗留超时阈值（分钟）：仅回收 updated_at 早于 now-阈值 的处理中文档 */
    private final long staleTimeoutMinutes;

    public StaleProcessingDocumentRecoveryRunner(
            DocumentMapper documentMapper,
            @Value("${document.ingestion.processing-timeout-minutes:30}") long staleTimeoutMinutes
    ) {
        this.documentMapper = documentMapper;
        this.staleTimeoutMinutes = staleTimeoutMinutes;
    }

    /**
     * 应用启动后执行一次遗留回收。
     *
     * @param args 应用启动参数
     */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        recoverStaleDocuments();
    }

    /**
     * 周期回收遗留的"处理中"文档。
     *
     * <p>每 5 分钟执行一次（{@code fixedDelay} 指上次执行结束到下次开始的间隔）。
     * 在事务中执行，确保标记操作的原子性。完成后输出回收数量或"无需回收"日志。</p>
     */
    @Scheduled(fixedDelay = 5 * 60 * 1000)
    @Transactional
    public void recoverStaleDocuments() {
        LocalDateTime now = LocalDateTime.now();
        // 仅回收「超过阈值时间仍处于处理中」的文档，避免误伤刚开始处理的文档。
        LocalDateTime staleBefore = now.minusMinutes(staleTimeoutMinutes);
        int recovered = documentMapper.markStaleProcessingDocumentsFailed(
                PROCESSING_STATUSES,
                DocumentStatus.FAILED.name(),
                DEFAULT_FAILURE_REASON,
                staleBefore,
                now
        );
        if (recovered > 0) {
            log.warn(
                    "周期回收遗留处理中文档: recoveredCount={}, staleTimeoutMinutes={}, staleBefore={}",
                    recovered, staleTimeoutMinutes, staleBefore
            );
        } else {
            log.debug("检查遗留处理中文档完成，无需回收（staleTimeoutMinutes={}）", staleTimeoutMinutes);
        }
    }
}
