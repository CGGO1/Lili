package com.lili.rag.api.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 文档处理结果回写请求（ingestion-service -> knowledge-service）。
 * <p>
 * 文档元数据表 {@code documents} 的属主是 knowledge-service，ingestion-service
 * 只能通过本接口回写处理结果，不允许直接写库——这是「一张表只有一个属主」原则的落地。
 * </p>
 * <p>
 * 所有字段均为可选：为 {@code null} 的字段不参与更新，因此同一个 DTO
 * 既能只写预览文本，也能只翻转状态，还能一次性提交「状态 + 失败原因 + 完成时间」。
 * </p>
 * <p>
 * <b>一处例外：</b>当 {@code status} 非空时，{@code failureReason} 会被<b>无条件覆盖</b>
 * （传 {@code null} 即清空）。因为「状态」与「失败原因」是一对绑定语义——
 * 文档从 FAILED 重试成功翻到 READY 时，上一次的失败原因必须一并抹掉，
 * 否则前端会看到「已就绪但仍显示报错」的脏数据。
 * </p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class DocumentStatusUpdateDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 目标状态，取值见 {@code DocumentStatus}；为空表示不改状态 */
    private String status;

    /**
     * 仅当文档当前处于该状态时才允许更新，用于乐观并发控制。
     * <p>为空表示不做前置状态校验。</p>
     */
    private String expectedStatus;

    /** 失败原因，仅 FAILED 时有意义；显式传空串可清空 */
    private String failureReason;

    /** 正文预览片段，由 ETL 清洗阶段回填 */
    private String previewText;

    /** 是否把 {@code processed_at} 更新为服务端当前时间 */
    private boolean touchProcessedAt;

    /** 便捷构造：仅回写状态（不校验前置状态，失败原因被一并清空） */
    public static DocumentStatusUpdateDTO ofStatus(String status) {
        DocumentStatusUpdateDTO dto = new DocumentStatusUpdateDTO();
        dto.setStatus(status);
        return dto;
    }

    /** 便捷构造：仅回写预览文本 */
    public static DocumentStatusUpdateDTO ofPreviewText(String previewText) {
        DocumentStatusUpdateDTO dto = new DocumentStatusUpdateDTO();
        dto.setPreviewText(previewText);
        return dto;
    }

    /** 便捷构造：回写终态（状态 + 失败原因 + 处理完成时间） */
    public static DocumentStatusUpdateDTO ofTerminalStatus(String status, String failureReason) {
        DocumentStatusUpdateDTO dto = new DocumentStatusUpdateDTO();
        dto.setStatus(status);
        dto.setFailureReason(failureReason);
        dto.setTouchProcessedAt(true);
        return dto;
    }
}
