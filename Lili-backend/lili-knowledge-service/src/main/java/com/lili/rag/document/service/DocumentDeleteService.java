package com.lili.rag.document.service;

import com.lili.rag.common.enums.DocumentStatus;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.model.entity.DocumentEntity;

import com.lili.rag.engine.storage.ObjectStorageService;
import com.lili.rag.api.client.IngestionChunkClient;
import com.lili.rag.api.group.GroupAccessGateway;
import com.lili.rag.document.service.DocumentPermissionService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 文档删除与重试服务。
 */
@Service
@Slf4j
public class DocumentDeleteService {

    private final DocumentMapper documentMapper;
    private final GroupAccessGateway groupAccessGateway;
    private final DocumentPermissionService documentPermissionService;
    private final IngestionChunkClient ingestionChunkClient;
    private final ObjectStorageService objectStorageService;
    private final ApplicationEventPublisher applicationEventPublisher;

    public DocumentDeleteService(DocumentMapper documentMapper,
                                 GroupAccessGateway groupAccessGateway,
                                 DocumentPermissionService documentPermissionService,
                                 IngestionChunkClient ingestionChunkClient,
                                 ObjectStorageService objectStorageService,
                                 ApplicationEventPublisher applicationEventPublisher) {
        this.documentMapper = documentMapper;
        this.groupAccessGateway = groupAccessGateway;
        this.documentPermissionService = documentPermissionService;
        this.ingestionChunkClient = ingestionChunkClient;
        this.objectStorageService = objectStorageService;
        this.applicationEventPublisher = applicationEventPublisher;
    }

    /**
     * 软删除文档。
     * <ul>
     *   <li>公共文档区（isPublic）：<b>仅文档上传者本人</b>可删除，群主 / 管理员及其他成员
     *       （含被单独授予 MANAGE 权限者）均无删除权限；</li>
     *   <li>普通群组：群组 OWNER（或系统管理员）可删除组内任意文档，
     *       普通成员（ADMIN / MEMBER）仅可删除自己上传的文档。</li>
     * </ul>
     */
    public void softDeleteDocument(Long userId, Long groupId, Long documentId) {
        requireGroupId(groupId);
        if (documentId == null || documentId <= 0) {
            throw new BusinessException("文档ID非法");
        }
        DocumentEntity document = documentMapper.selectByIdAndGroupId(documentId, groupId);
        if (document == null || Boolean.TRUE.equals(document.getDeleted())) {
            throw new BusinessException("文档不存在或已删除");
        }
        if (groupAccessGateway.isPublicGroup(groupId, userId)) {
            // 公共文档区：仅文档上传者可删除，覆盖群组级（OWNER / ADMIN）与管理级（MANAGE）判定；
            // 即使上传者只是普通成员，也可删除自己上传的文件。
            if (document.getUploaderUserId() == null || !document.getUploaderUserId().equals(userId)) {
                throw new BusinessException("公共文档区的文件仅上传者本人可删除");
            }
        } else {
            groupAccessGateway.requireGroupUploader(groupId);
            documentPermissionService.requireDocumentManageable(documentId, userId);
        }
        log.info("开始软删除文档: groupId={}, documentId={}, operatorUserId={}",
                groupId, documentId, userId);
        String storageBucket = document.getStorageBucket();
        String storageObjectKey = document.getStorageObjectKey();
        // 秒传场景下多个文档可能复用同一份对象存储文件，需确认当前文档是否该对象的最后一个引用，
        // 仅当没有其他未删除文档引用时才真正删除底层物理文件，避免误删兄弟文档。
        boolean isLastReference = documentMapper.countActiveDocumentsByStorageKeyExcluding(
                documentId, storageBucket, storageObjectKey) == 0;
        if (documentMapper.markDeleted(documentId, groupId) == 0) {
            throw new BusinessException("文档不存在或已删除");
        }
        ingestionChunkClient.purgeDocument(documentId);
        if (isLastReference && storageBucket != null && storageObjectKey != null) {
            try {
                objectStorageService.deleteObject(storageBucket, storageObjectKey);
                log.info("已删除对象存储物理文件: bucket={}, objectKey={}", storageBucket, storageObjectKey);
            } catch (RuntimeException storageException) {
                // 物理文件清理失败不应回滚已完成的数据库软删除，记录告警以便后续人工/定时补偿清理
                log.warn("删除对象存储物理文件失败（数据库已软删除，需手动清理）: bucket={}, objectKey={}, reason={}",
                        storageBucket, storageObjectKey, storageException.getMessage());
            }
        }
        log.info("文档软删除完成: groupId={}, documentId={}", groupId, documentId);
    }

    /** 重新处理失败的文档，需群组管理员权限 */
    @Transactional
    public void retryFailedDocumentIngestion(Long userId, Long groupId, Long documentId) {
        requireGroupId(groupId);
        groupAccessGateway.requireGroupUploader(groupId);
        documentPermissionService.requireDocumentManageable(documentId, userId);
        if (documentId == null || documentId <= 0) {
            throw new BusinessException("文档ID非法");
        }
        DocumentEntity document = documentMapper.selectByIdAndGroupId(documentId, groupId);
        if (document == null) {
            throw new BusinessException("文档不存在或已删除");
        }
        if (!DocumentStatus.FAILED.name().equals(document.getStatus())) {
            throw new BusinessException("仅失败文档支持重新处理");
        }
        log.info("开始重试失败文档摄入: documentId={}, groupId={}", documentId, groupId);
        int updated = documentMapper.update(null, new LambdaUpdateWrapper<DocumentEntity>()
                .eq(DocumentEntity::getId, documentId)
                .eq(DocumentEntity::getGroupId, groupId)
                .set(DocumentEntity::getStatus, DocumentStatus.PROCESSING.name())
                .set(DocumentEntity::getFailureReason, null)
                .set(DocumentEntity::getProcessedAt, null)
        );
        if (updated == 0) {
            throw new BusinessException("重置文档状态失败");
        }
        applicationEventPublisher.publishEvent(new DocumentIngestionRequestedEvent(documentId, groupId));
        log.info("失败文档重试已触发: documentId={}, groupId={}, newStatus={}", documentId, groupId, DocumentStatus.PROCESSING.name());
    }

    private void requireGroupId(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
    }
}
