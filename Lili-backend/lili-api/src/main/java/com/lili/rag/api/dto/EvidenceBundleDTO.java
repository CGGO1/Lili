package com.lili.rag.api.dto;

import com.lili.rag.qa.model.EvidenceLevel;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 检索证据束的传输态（retrieval-service -> qa-service）。
 *
 * @see EvidenceDocumentDTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvidenceBundleDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 命中的证据片段，按最终排序 */
    private List<EvidenceDocumentDTO> documents;

    /** 证据充分度 */
    private EvidenceLevel evidenceLevel;

    /** 给大模型的回答策略提示 */
    private String evidenceGuidance;

    /** 空结果：检索服务不可用时的安全默认值——宁可拒答，不可幻觉 */
    public static EvidenceBundleDTO empty() {
        return new EvidenceBundleDTO(List.of(), EvidenceLevel.NONE, "当前没有可用证据，必须直接拒答。");
    }
}
