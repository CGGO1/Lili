package com.lili.rag.document.service;

import com.lili.rag.common.enums.DocumentStatus;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.document.model.vo.DocumentDownloadVO;
import com.lili.rag.document.service.DocumentPermissionService;
import com.lili.rag.engine.storage.ObjectStorageService;
import com.lili.rag.api.group.GroupAccessGateway;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.InputStream;

/**
 * 文档下载服务。
 */
@Service
public class DocumentDownloadService {

    private final DocumentMapper documentMapper;
    private final GroupAccessGateway groupAccessGateway;
    private final DocumentPermissionService documentPermissionService;
    private final ObjectStorageService objectStorageService;

    public DocumentDownloadService(DocumentMapper documentMapper,
                                   GroupAccessGateway groupAccessGateway,
                                   DocumentPermissionService documentPermissionService,
                                   ObjectStorageService objectStorageService) {
        this.documentMapper = documentMapper;
        this.groupAccessGateway = groupAccessGateway;
        this.documentPermissionService = documentPermissionService;
        this.objectStorageService = objectStorageService;
    }

    /** 获取文档下载信息，需对文档有查看权限 */
    public DocumentDownloadVO downloadDocument(Long userId, Long groupId, Long documentId) {
        requireGroupId(groupId);
        documentPermissionService.requireDocumentVisible(documentId, userId);
        if (documentId == null || documentId <= 0) {
            throw new BusinessException("文档ID非法");
        }
        DocumentEntity document = documentMapper.selectByIdAndGroupId(documentId, groupId);
        if (document == null) {
            throw new BusinessException("文档不存在或已删除");
        }
        if (!DocumentStatus.READY.name().equals(document.getStatus())) {
            throw new BusinessException("文档尚未就绪，暂不可下载");
        }
        if (!StringUtils.hasText(document.getStorageBucket())
                || !StringUtils.hasText(document.getStorageObjectKey())) {
            throw new BusinessException("文档存储信息缺失");
        }
        InputStream inputStream = objectStorageService.getObject(
                document.getStorageBucket(), document.getStorageObjectKey());
        DocumentDownloadVO downloadInfo = new DocumentDownloadVO();
        downloadInfo.setInputStream(inputStream);
        downloadInfo.setFileName(document.getFileName());
        downloadInfo.setContentType(document.getContentType());
        downloadInfo.setFileSize(document.getFileSize());
        return downloadInfo;
    }

    private void requireGroupId(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
    }
}
