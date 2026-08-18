package com.lili.rag.common.enums;

/** 文档级用户权限。 */
public enum DocumentPermission {
    /** 查看：可浏览、预览、下载、评论文档内容 */
    VIEW,
    /** 管理：在 VIEW 基础上，可删除文档、重新处理失败文档，以及把权限再授予其他成员 */
    MANAGE
}
