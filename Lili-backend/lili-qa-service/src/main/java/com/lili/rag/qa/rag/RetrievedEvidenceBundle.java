package com.lili.rag.qa.rag;

import com.lili.rag.qa.model.EvidenceLevel;
import org.springframework.ai.document.Document;

import java.util.List;

/**
 * 检索证据束（qa-service 进程内视图）。
 * <p>
 * 与 retrieval-service 内部的同名类型形状一致，但二者<b>不共享 class</b>：
 * 服务边界上传输的是 {@link com.lili.rag.api.dto.EvidenceBundleDTO}，
 * 由 {@link ReadyChunkDocumentRetriever} 负责把 DTO 还原为本类型。
 * </p>
 * <p>
 * 之所以不把本类型下沉到 lili-api，是因为它持有 Spring AI 的
 * {@link Document}（含 embedding、media 等字段）—— 契约层若引入该类型，
 * 会把 Spring AI 的版本约束传染给所有服务，且序列化体积与兼容性都不可控。
 * </p>
 *
 * @param documents        证据文档列表，已按最终排序
 * @param evidenceLevel    证据充分度等级
 * @param evidenceGuidance 回答策略提示，注入 Prompt 约束模型行为
 */
public record RetrievedEvidenceBundle(
        List<Document> documents,
        EvidenceLevel evidenceLevel,
        String evidenceGuidance
) {

    /**
     * 空证据束：检索无命中或 retrieval-service 不可用时的安全默认值。
     *
     * @return 证据等级为 {@link EvidenceLevel#NONE} 的空证据束
     */
    public static RetrievedEvidenceBundle empty() {
        return new RetrievedEvidenceBundle(
                List.of(),
                EvidenceLevel.NONE,
                "当前没有可用证据，必须直接拒答。"
        );
    }
}
