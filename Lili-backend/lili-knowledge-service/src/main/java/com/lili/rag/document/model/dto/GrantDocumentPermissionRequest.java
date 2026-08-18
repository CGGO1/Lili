package com.lili.rag.document.model.dto;

import lombok.Data;

/**
 * 授予文档用户权限请求。
 */
@Data
public class GrantDocumentPermissionRequest {
    /** 被授权用户 ID */
    private Long userId;
    /** 权限级别：VIEW / MANAGE */
    private String permission;
}
