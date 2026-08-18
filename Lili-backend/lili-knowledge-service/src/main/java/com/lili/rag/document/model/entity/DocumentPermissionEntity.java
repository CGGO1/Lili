package com.lili.rag.document.model.entity;

import com.lili.rag.common.enums.DocumentPermission;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文档用户权限实体，对应 document_permissions 表。
 * <p>
 * 一条记录表示某个用户（user_id）对某个文档（document_id）拥有某种权限（permission）。
 * 文档上传者（所有者）默认拥有 MANAGE 权限，并在上传时显式写入一行。
 * 非所有者默认不可见文档，必须被显式授予 VIEW 或 MANAGE 权限。
 * </p>
 */
@Data
@TableName("document_permissions")
public class DocumentPermissionEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 文档 ID，外键引用 documents 表 */
    private Long documentId;

    /** 被授权用户 ID，外键引用 users 表 */
    private Long userId;

    /** 权限级别：VIEW / MANAGE */
    private DocumentPermission permission;

    /** 授权人用户 ID，外键引用 users 表 */
    private Long grantedBy;

    /** 授权时间 */
    private LocalDateTime createdAt;
}
