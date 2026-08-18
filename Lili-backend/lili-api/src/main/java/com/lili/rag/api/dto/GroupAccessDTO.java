package com.lili.rag.api.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 群组访问权限视图（identity-service 对内暴露）。
 * <p>
 * 一次调用把「是否成员 / 是否群主 / 能否上传 / 角色」全部带回，
 * 避免调用方为了几个布尔值发起多次远程调用。
 * </p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GroupAccessDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 群组是否存在且处于可用状态 */
    private boolean groupActive;

    /** 当前用户是否为该群组的有效成员 */
    private boolean member;

    /** 当前用户是否为群主 */
    private boolean owner;

    /** 当前用户是否具备上传权限（群主或 UPLOADER 角色） */
    private boolean uploader;

    /** 成员角色字面量（OWNER / UPLOADER / MEMBER），非成员为 null */
    private String role;

    /** 是否为公开文档区：所有用户隐式可读，但上传/管理仍需群主或管理员角色 */
    private boolean publicGroup;

    /** 无权限的空视图 */
    public static GroupAccessDTO denied() {
        return new GroupAccessDTO(false, false, false, false, null, false);
    }

    /** 公开文档区的视图：人人可读（member=true），上传/管理由 owner/uploader 决定 */
    public static GroupAccessDTO publicView(boolean groupActive, boolean owner, boolean uploader, String role) {
        return new GroupAccessDTO(groupActive, true, owner, uploader, role, true);
    }
}
