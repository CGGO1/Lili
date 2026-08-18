package com.lili.rag.document.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.enums.DocumentStatus;
import com.lili.rag.common.enums.SystemRole;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.document.mapper.DocumentMapper;
import com.lili.rag.document.model.dto.DocumentQuery;
import com.lili.rag.document.model.vo.DocumentListItemVO;
import com.lili.rag.api.group.GroupAccessGateway;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 文档查询服务。
 */
@Service
public class DocumentQueryService {

    private final DocumentMapper documentMapper;
    private final GroupAccessGateway groupAccessGateway;
    private final CurrentUserService currentUserService;

    public DocumentQueryService(DocumentMapper documentMapper,
                                GroupAccessGateway groupAccessGateway,
                                CurrentUserService currentUserService) {
        this.documentMapper = documentMapper;
        this.groupAccessGateway = groupAccessGateway;
        this.currentUserService = currentUserService;
    }

    /** 查询文档列表，按查询条件筛选当前用户有权查看的文档 */
    public List<DocumentListItemVO> listDocuments(DocumentQuery query) {
        DocumentQuery validatedQuery = normalizeQuery(query);
        return documentMapper.selectReadableDocuments(validatedQuery);
    }

    private DocumentQuery normalizeQuery(DocumentQuery query) {
        DocumentQuery safeQuery = query == null ? new DocumentQuery() : query;
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        safeQuery.setCurrentUserId(currentUser.userId());
        safeQuery.setSystemAdmin(currentUser.systemRole() == SystemRole.ADMIN);
        if (safeQuery.getGroupId() != null) {
            requireGroupId(safeQuery.getGroupId());
            groupAccessGateway.requireGroupReadable(safeQuery.getGroupId());
        }
        if (safeQuery.getUploaderUserId() != null && safeQuery.getUploaderUserId() <= 0) {
            throw new BusinessException("uploaderUserId 非法");
        }
        if (safeQuery.getUploadedFrom() != null
                && safeQuery.getUploadedTo() != null
                && safeQuery.getUploadedFrom().isAfter(safeQuery.getUploadedTo())) {
            throw new BusinessException("uploadedFrom 不能晚于 uploadedTo");
        }
        if (StringUtils.hasText(safeQuery.getGroupRelation())) {
            safeQuery.setGroupRelation(normalizeGroupRelation(safeQuery.getGroupRelation()));
        }
        if (StringUtils.hasText(safeQuery.getStatus())) {
            safeQuery.setStatus(normalizeStatus(safeQuery.getStatus()));
        }
        if (StringUtils.hasText(safeQuery.getFileName())) {
            safeQuery.setFileName(safeQuery.getFileName().trim());
        }
        return safeQuery;
    }

    private String normalizeGroupRelation(String groupRelation) {
        String normalized = groupRelation.trim().toUpperCase();
        return switch (normalized) {
            case "OWNER", "OWNED" -> "OWNED";
            case "MEMBER", "JOINED" -> "JOINED";
            default -> throw new BusinessException("groupRelation 非法");
        };
    }

    private String normalizeStatus(String status) {
        try {
            return DocumentStatus.valueOf(status.trim().toUpperCase()).name();
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("status 非法");
        }
    }

    private void requireGroupId(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
    }
}
