package com.lili.rag.document.mapper;

import com.lili.rag.common.enums.DocumentPermission;
import com.lili.rag.document.model.entity.DocumentPermissionEntity;
import com.lili.rag.document.model.vo.DocumentPermissionView;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 文档用户权限 Mapper。
 */
@Mapper
public interface DocumentPermissionMapper extends BaseMapper<DocumentPermissionEntity> {

    /** 查询某文档对某用户的权限记录（无则返回 null） */
    DocumentPermissionEntity selectByDocumentIdAndUserId(
            @Param("documentId") Long documentId,
            @Param("userId") Long userId);

    /** 查询某文档的全部权限记录（含授权用户信息） */
    List<DocumentPermissionView> selectPermissionsWithUser(@Param("documentId") Long documentId);

    /** 统计某文档被授权（含所有者）的用户数量 */
    long countByDocumentId(@Param("documentId") Long documentId);

    /** 删除某文档对某用户的权限记录 */
    int deleteByDocumentIdAndUserId(
            @Param("documentId") Long documentId,
            @Param("userId") Long userId);

    /** 删除某文档的全部权限记录（文档删除时清理，FK 级联也可） */
    int deleteByDocumentId(@Param("documentId") Long documentId);

    /**
     * 查询某用户在某群组内可见的文档 ID 集合（自己上传的 + 被显式授权的）。
     * <p>用于 RAG 检索阶段的文档级可见性过滤，避免通过问答绕过 ACL。</p>
     */
    List<Long> selectVisibleDocumentIds(
            @Param("groupId") Long groupId,
            @Param("userId") Long userId);

    /** 插入或更新某文档对某用户的权限（按唯一键冲突合并） */
    int upsertPermission(
            @Param("documentId") Long documentId,
            @Param("userId") Long userId,
            @Param("permission") DocumentPermission permission,
            @Param("grantedBy") Long grantedBy);
}
