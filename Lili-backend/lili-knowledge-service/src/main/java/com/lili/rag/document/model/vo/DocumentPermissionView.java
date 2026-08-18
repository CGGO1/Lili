package com.lili.rag.document.model.vo;

import com.lili.rag.common.enums.DocumentPermission;
import lombok.Data;

/**
 * 文档权限视图，包含被授权用户的基本信息与权限级别，用于权限管理弹窗展示。
 */
@Data
public class DocumentPermissionView {

    /** 文档 ID */
    private Long documentId;

    /** 被授权用户 ID */
    private Long userId;

    /** 被授权用户登录名（user_code） */
    private String userCode;

    /** 被授权用户显示名称 */
    private String displayName;

    /** 权限级别：VIEW / MANAGE */
    private DocumentPermission permission;

    /** 授权人用户 ID */
    private Long grantedBy;

    /** 是否为文档所有者（所有者始终拥有 MANAGE，不可被撤销） */
    private Boolean isOwner;
}
