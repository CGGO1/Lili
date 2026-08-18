package com.lili.rag.document.model.dto;

import lombok.Data;

import java.util.List;

/**
 * 批量授予文档权限请求。
 * <p>
 * 授权范围优先级：
 * <ul>
 *   <li>scope = ADMINS：仅授权给群组内的管理员（OWNER + ADMIN，不含文档所有者）；</li>
 *   <li>userIds 非空：逐个授权给指定成员；</li>
 *   <li>其余（scope 为空且 userIds 为空）：授权给群组内全部成员（不含文档所有者）。</li>
 * </ul>
 */
@Data
public class BatchGrantDocumentPermissionRequest {
    /** 被授权用户 ID 列表（为空且 scope 为空时表示授权给全组成员） */
    private List<Long> userIds;
    /** 权限级别：VIEW / MANAGE */
    private String permission;
    /** 授权范围：ADMINS=仅群组 owner/admin；为空表示按 userIds 或全组成员处理 */
    private String scope;
}
