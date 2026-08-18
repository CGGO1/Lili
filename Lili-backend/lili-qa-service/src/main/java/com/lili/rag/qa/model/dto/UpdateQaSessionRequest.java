package com.lili.rag.qa.model.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 重命名 QA 会话请求。 */
public record UpdateQaSessionRequest(
        @NotBlank(message = "title 不能为空")
        @Size(max = 255, message = "title 长度不能超过 255")
        String title
) {
}
