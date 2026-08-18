package com.lili.rag.ocr.model.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/** OCR 识别请求。 */
@Data
public class OcrRecognizeRequest {

    /** 识别类型编码（如 GENERAL） */
    @NotBlank(message = "识别类型不能为空")
    private String recogTypeCode;

    /**
     * 图片（兼容旧调用）：data URL（data:image/...;base64,...）或 /api/files/ 代理地址，最多 8 张。
     * 与 {@link #files} 二选一即可，两者都存在时合并处理。
     */
    private List<String> images;

    /**
     * 文件（推荐）：上传 /api/files/chat-media 后返回的代理地址 + 媒体类型。
     * 支持图片、PDF、Word、Excel、PPT、TXT/CSV/JSON/MD 等，与 AI 助手上传格式一致。
     */
    private List<OcrInputFile> files;

    /** 可选：指定输出结构编码（默认取识别类型的默认结构） */
    private String schemaCode;

    /** 可选：指定 Prompt 模板 ID（默认取识别类型的默认模板） */
    private Long promptTemplateId;

    /** 可选：指定模型 ID 列表（默认全部启用模型） */
    private List<String> modelIds;

    /** 可选：关联知识库群组（用于用量统计归属） */
    private Long groupId;

    /** 单个待识别文件：代理地址 + 媒体类型（image/file）。 */
    @Data
    public static class OcrInputFile {
        /** 代理地址（/api/files/...）或 data URL */
        @NotBlank(message = "文件地址不能为空")
        private String url;

        /** 媒体类型：image | file（缺省按 image 处理） */
        private String kind = "image";

        /** 原始文件名（可选，仅用于展示/审计） */
        private String name;

        /** MIME 类型（可选） */
        private String mimeType;
    }
}
