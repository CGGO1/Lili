package com.lili.rag.document.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.enums.DocumentPermission;
import com.lili.rag.common.enums.SystemRole;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.mapper.DocumentPermissionMapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.document.model.entity.DocumentPermissionEntity;
import com.lili.rag.document.model.vo.DocumentPermissionView;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import com.lili.rag.api.group.GroupAccessGateway;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 文档用户权限服务（文档级 ACL）。
 * <p>
 * 权限模型：
 * <ul>
 *   <li>文档上传者（所有者）默认且始终拥有 MANAGE 权限；</li>
 *   <li>其他用户默认不可见文档，必须被显式授予 VIEW 或 MANAGE 权限；</li>
 *   <li>VIEW 可读、预览、下载、评论；MANAGE 在 VIEW 基础上可删除/重试/再授权；</li>
 *   <li>群主 / 管理员也没有特权，默认同样不可见，需被所有者单独授权（最严格模型）；</li>
 *   <li>系统管理员为超级用户，可查看 / 管理全部文档。</li>
 * </ul>
 */
@Slf4j
@Service
public class DocumentPermissionService {

    private final DocumentPermissionMapper permissionMapper;
    private final DocumentMapper documentMapper;
    /** 群组权限网关：拆分后群组成员关系归 identity-service 所有，此处经 Feign 远程判定 */
    private final GroupAccessGateway groupAccessGateway;
    private final CurrentUserService currentUserService;

    public DocumentPermissionService(
            DocumentPermissionMapper permissionMapper,
            DocumentMapper documentMapper,
            GroupAccessGateway groupAccessGateway,
            CurrentUserService currentUserService) {
        this.permissionMapper = permissionMapper;
        this.documentMapper = documentMapper;
        this.groupAccessGateway = groupAccessGateway;
        this.currentUserService = currentUserService;
    }

    /** 当前用户是否可查看该文档（所有者、已被授权或系统管理员） */
    public boolean canView(Long documentId, Long userId) {
        if (isSystemAdmin()) {
            return true;
        }
        DocumentEntity doc = loadDocument(documentId);
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId)) {
            return true;
        }
        if (isPublicGroup(doc.getGroupId(), userId)) {
            return true;
        }
        return permissionMapper.selectByDocumentIdAndUserId(documentId, userId) != null;
    }

    /** 当前用户是否可管理该文档（所有者、已被授予 MANAGE 或系统管理员） */
    public boolean canManage(Long documentId, Long userId) {
        if (isSystemAdmin()) {
            return true;
        }
        DocumentEntity doc = loadDocument(documentId);
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId)) {
            return true;
        }
        DocumentPermissionEntity permission = permissionMapper.selectByDocumentIdAndUserId(documentId, userId);
        return permission != null && DocumentPermission.MANAGE == permission.getPermission();
    }

    /** 校验当前用户可查看该文档，否则抛异常 */
    public void requireDocumentVisible(Long documentId, Long userId) {
        if (!canView(documentId, userId)) {
            throw new BusinessException("无权访问该文档");
        }
    }

    /** 校验当前用户可管理该文档，否则抛异常 */
    public void requireDocumentManageable(Long documentId, Long userId) {
        if (!canManage(documentId, userId)) {
            throw new BusinessException("无权管理该文档");
        }
    }

    /**
     * 当前用户是否为该文档的「权限管理员」：系统管理员、文档所有者、或群组的群主/管理员。
     * 权限管理员可授予/撤销 VIEW 权限，但只有文档所有者或系统管理员才能授予/调整 MANAGE 级别。
     */
    public boolean isPermissionManager(Long documentId, Long userId) {
        if (isSystemAdmin()) {
            return true;
        }
        DocumentEntity doc = loadDocument(documentId);
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId)) {
            return true;
        }
        return isGroupAdmin(doc.getGroupId(), userId);
    }

    /** 校验当前用户为权限管理员，否则抛异常 */
    public void requirePermissionManager(Long documentId, Long userId) {
        if (!isPermissionManager(documentId, userId)) {
            throw new BusinessException("无权管理该文档的访问权限");
        }
    }

    /** 当前用户是否为文档所有者或系统管理员（唯一可授予/调整 MANAGE 的角色） */
    private boolean isDirectOwner(Long documentId, Long userId) {
        if (isSystemAdmin()) {
            return true;
        }
        DocumentEntity doc = loadDocument(documentId);
        return doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId);
    }

    /** 当前用户在群组中是否为群主或管理员（经 identity-service 远程判定） */
    private boolean isGroupAdmin(Long groupId, Long userId) {
        if (groupId == null || userId == null) {
            return false;
        }
        return groupAccessGateway.isGroupManager(groupId, userId);
    }

    /** 校验操作者是否有权将权限设置为指定级别：只有文档所有者/系统管理员可授予 MANAGE */
    private void assertCanGrantLevel(Long documentId, Long operatorId, DocumentPermission level) {
        if (level == DocumentPermission.MANAGE && !isDirectOwner(documentId, operatorId)) {
            throw new BusinessException("只有文档所有者才能授予「管理者」权限");
        }
    }

    /** 查看或管理的统一准入：可查看该文档，或为该文档的权限管理员 */
    public boolean canViewOrManage(Long documentId, Long userId) {
        return canView(documentId, userId) || isPermissionManager(documentId, userId);
    }

    /** 校验当前用户可查看或管理该文档，否则抛异常 */
    public void requireViewOrManage(Long documentId, Long userId) {
        if (!canViewOrManage(documentId, userId)) {
            throw new BusinessException("无权访问该文档");
        }
    }

    /** 查询当前用户对某文档的权限级别（无权限返回 null，系统管理员为 MANAGE） */
    public DocumentPermission getPermissionFor(Long documentId, Long userId) {
        if (isSystemAdmin()) {
            return DocumentPermission.MANAGE;
        }
        DocumentEntity doc = loadDocument(documentId);
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId)) {
            return DocumentPermission.MANAGE;
        }
        if (isPublicGroup(doc.getGroupId(), userId)) {
            return DocumentPermission.VIEW;
        }
        DocumentPermissionEntity permission = permissionMapper.selectByDocumentIdAndUserId(documentId, userId);
        return permission == null ? null : permission.getPermission();
    }

    /** 文档上传完成后为所有者写入 MANAGE 权限行 */
    @Transactional
    public void createOwnerPermission(Long documentId, Long ownerId) {
        permissionMapper.upsertPermission(documentId, ownerId, DocumentPermission.MANAGE, ownerId);
        log.info("为文档所有者写入 MANAGE 权限: documentId={}, ownerId={}", documentId, ownerId);
    }

    /** 授权或更新某用户对该文档的权限（需操作者具备 MANAGE 权限） */
    @Transactional
    public void grant(Long documentId, Long targetUserId, DocumentPermission permission, Long grantedBy) {
        DocumentEntity doc = loadDocument(documentId);
        requirePermissionManager(documentId, grantedBy);
        assertCanGrantLevel(documentId, grantedBy, permission);
        if (!isGroupMember(doc.getGroupId(), targetUserId)) {
            throw new BusinessException("只能将权限授予本群组内的成员");
        }
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(targetUserId)) {
            throw new BusinessException("文档所有者默认可管理，无需授权");
        }
        permissionMapper.upsertPermission(documentId, targetUserId, permission, grantedBy);
        log.info("文档授权: documentId={}, targetUserId={}, permission={}, grantedBy={}",
                documentId, targetUserId, permission, grantedBy);
    }

    /** 更新某用户对该文档的权限级别（需操作者具备 MANAGE 权限） */
    @Transactional
    public void updatePermission(Long documentId, Long targetUserId, DocumentPermission permission, Long grantedBy) {
        DocumentEntity doc = loadDocument(documentId);
        requirePermissionManager(documentId, grantedBy);
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(targetUserId)) {
            throw new BusinessException("不能修改文档所有者的权限");
        }
        DocumentPermissionEntity existing = permissionMapper.selectByDocumentIdAndUserId(documentId, targetUserId);
        if (existing == null) {
            throw new BusinessException("该用户尚未被授权");
        }
        // 非文档所有者不能调整「管理者」级别（既不能升级也不能降级）
        if (existing.getPermission() == DocumentPermission.MANAGE && !isDirectOwner(documentId, grantedBy)) {
            throw new BusinessException("只有文档所有者才能调整「管理者」的权限");
        }
        assertCanGrantLevel(documentId, grantedBy, permission);
        permissionMapper.upsertPermission(documentId, targetUserId, permission, grantedBy);
        log.info("文档权限更新: documentId={}, targetUserId={}, permission={}, grantedBy={}",
                documentId, targetUserId, permission, grantedBy);
    }

    /** 撤销某用户对该文档的权限（需操作者具备 MANAGE 权限） */
    @Transactional
    public void revoke(Long documentId, Long targetUserId, Long operatorId) {
        DocumentEntity doc = loadDocument(documentId);
        requirePermissionManager(documentId, operatorId);
        if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(targetUserId)) {
            throw new BusinessException("不能撤销文档所有者的权限");
        }
        DocumentPermissionEntity existing = permissionMapper.selectByDocumentIdAndUserId(documentId, targetUserId);
        // 非文档所有者不能撤销「管理者」的权限
        if (existing != null && existing.getPermission() == DocumentPermission.MANAGE && !isDirectOwner(documentId, operatorId)) {
            throw new BusinessException("只有文档所有者才能撤销「管理者」的权限");
        }
        permissionMapper.deleteByDocumentIdAndUserId(documentId, targetUserId);
        log.info("文档权限撤销: documentId={}, targetUserId={}, operatorId={}", documentId, targetUserId, operatorId);
    }

    /** 批量授权：将权限授予群组内全部成员（不含所有者） */
    @Transactional
    public void grantAllMembers(Long documentId, DocumentPermission permission, Long grantedBy) {
        DocumentEntity doc = loadDocument(documentId);
        requirePermissionManager(documentId, grantedBy);
        assertCanGrantLevel(documentId, grantedBy, permission);
        List<GroupMemberResponse> members = groupAccessGateway.listMembers(doc.getGroupId());
        if (CollectionUtils.isEmpty(members)) {
            return;
        }
        for (GroupMemberResponse member : members) {
            Long userId = member.userId();
            if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId)) {
                continue;
            }
            permissionMapper.upsertPermission(documentId, userId, permission, grantedBy);
        }
        log.info("文档权限批量授予全组成员: documentId={}, permission={}, grantedBy={}, count={}",
                documentId, permission, grantedBy, members.size());
    }

    /** 批量授权：将权限授予群组内的管理员（OWNER + ADMIN，不含文档所有者） */
    @Transactional
    public void grantAdmins(Long documentId, DocumentPermission permission, Long grantedBy) {
        DocumentEntity doc = loadDocument(documentId);
        requirePermissionManager(documentId, grantedBy);
        assertCanGrantLevel(documentId, grantedBy, permission);
        List<GroupMemberResponse> members = groupAccessGateway.listMembers(doc.getGroupId());
        if (CollectionUtils.isEmpty(members)) {
            return;
        }
        for (GroupMemberResponse member : members) {
            if (member.role() == null) {
                continue;
            }
            if (!"OWNER".equalsIgnoreCase(member.role()) && !"ADMIN".equalsIgnoreCase(member.role())) {
                continue;
            }
            Long userId = member.userId();
            if (doc.getUploaderUserId() != null && doc.getUploaderUserId().equals(userId)) {
                continue;
            }
            permissionMapper.upsertPermission(documentId, userId, permission, grantedBy);
        }
        log.info("文档权限批量授予管理员: documentId={}, permission={}, grantedBy={}", documentId, permission, grantedBy);
    }

    /** 查询某文档的全部权限记录（含所有者），用于权限管理弹窗 */
    public List<DocumentPermissionView> listPermissions(Long documentId) {
        loadDocument(documentId);
        return permissionMapper.selectPermissionsWithUser(documentId);
    }

    /**
     * 查询某用户在某群组内可见的文档 ID 集合（自己上传的 + 被显式授权的）。
     * <p>供 RAG 检索链路做可见性过滤使用，返回空集合表示该用户在此群组内无任何可见文档。</p>
     */
    public Set<Long> getVisibleDocumentIds(Long groupId, Long userId) {
        if (groupId == null || userId == null) {
            return Set.of();
        }
        if (isPublicGroup(groupId, userId)) {
            List<DocumentEntity> docs = documentMapper.selectList(
                    new LambdaQueryWrapper<DocumentEntity>()
                            .eq(DocumentEntity::getGroupId, groupId)
                            .eq(DocumentEntity::getDeleted, false));
            return docs.stream()
                    .map(DocumentEntity::getId)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        }
        List<Long> ids = permissionMapper.selectVisibleDocumentIds(groupId, userId);
        if (CollectionUtils.isEmpty(ids)) {
            return Set.of();
        }
        return new LinkedHashSet<>(ids);
    }

    private DocumentEntity loadDocument(Long documentId) {
        if (documentId == null || documentId <= 0) {
            throw new BusinessException("文档ID非法");
        }
        DocumentEntity doc = documentMapper.selectById(documentId);
        if (doc == null || Boolean.TRUE.equals(doc.getDeleted())) {
            throw new BusinessException("文档不存在或已删除");
        }
        return doc;
    }

    private boolean isGroupMember(Long groupId, Long userId) {
        return groupAccessGateway.isMember(groupId, userId);
    }

    /** 判断群组是否为公开文档区（公开区文档全员可读） */
    private boolean isPublicGroup(Long groupId, Long userId) {
        return groupAccessGateway.isPublicGroup(groupId, userId);
    }

    private boolean isSystemAdmin() {
        try {
            return currentUserService.requireBusinessUser().systemRole() == SystemRole.ADMIN;
        } catch (BusinessException e) {
            return false;
        }
    }
}
