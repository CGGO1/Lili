package com.lili.rag.common.enums;

/** 知识库/分组内角色 */
public enum GroupRole {
    /** 创建者/拥有者，拥有群组全部权限（管理成员、审批、上传等） */
    OWNER,
    /** 管理员，可在群组内上传文档、查看内容，但不能管理成员或解散群组 */
    ADMIN,
    /** 普通成员，仅可查看群组内容 */
    MEMBER
}
