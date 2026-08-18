package com.lili.rag.qa.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.api.group.GroupAccessGateway;
import com.lili.rag.qa.mapper.QaSessionMapper;
import com.lili.rag.qa.model.dto.AskQuestionRequest;
import com.lili.rag.qa.model.dto.UpdateQaSessionRequest;
import com.lili.rag.qa.model.entity.QaSessionEntity;
import com.lili.rag.qa.model.vo.QaSessionDetailVO;
import com.lili.rag.qa.model.vo.QaSessionListItemVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/** QA 会话管理服务。 */
@Service
public class QaSessionService {

    private static final String DEFAULT_SESSION_TITLE = "新会话";
    private static final String ACTIVE_STATUS = "ACTIVE";

    private final QaSessionMapper qaSessionMapper;
    private final CurrentUserService currentUserService;
    private final GroupAccessGateway groupAccessGateway;

    public QaSessionService(
            QaSessionMapper qaSessionMapper,
            CurrentUserService currentUserService,
            GroupAccessGateway groupAccessGateway
    ) {
        this.qaSessionMapper = qaSessionMapper;
        this.currentUserService = currentUserService;
        this.groupAccessGateway = groupAccessGateway;
    }

    /** 创建新会话。 */
    @Transactional
    public QaSessionDetailVO createSession(Long groupId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        Long requiredGroupId = requireGroupId(groupId);
        groupAccessGateway.requireGroupReadable(requiredGroupId);
        QaSessionEntity entity = buildNewSession(currentUser.userId(), requiredGroupId);
        int affectedRows = qaSessionMapper.insert(entity);
        if (affectedRows != 1 || entity.getId() == null) {
            throw new BusinessException("创建会话失败");
        }
        return toDetailVO(entity);
    }

    /** 为一次提问解析或创建会话。 */
    @Transactional
    public QaSessionEntity resolveSessionForAsk(Long userId, AskQuestionRequest request) {
        Long groupId = requireGroupId(request.getGroupId());
        Long sessionId = request.getSessionId();
        if (sessionId != null && sessionId > 0) {
            QaSessionEntity session = qaSessionMapper.selectByIdAndUserId(sessionId, userId);
            if (session == null) {
                throw new BusinessException("会话不存在");
            }
            if (!groupId.equals(session.getGroupId())) {
                throw new BusinessException("会话与目标群组不匹配");
            }
            return session;
        }
        QaSessionEntity entity = buildNewSession(userId, groupId);
        int affectedRows = qaSessionMapper.insert(entity);
        if (affectedRows != 1 || entity.getId() == null) {
            throw new BusinessException("创建会话失败");
        }
        return entity;
    }

    /** 查询当前用户的会话列表。 */
    public List<QaSessionListItemVO> listSessions() {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        return qaSessionMapper.selectByUserIdOrderByLastMessageAtDesc(currentUser.userId()).stream()
                .map(this::toListItemVO)
                .toList();
    }

    /** 查询会话详情。 */
    public QaSessionDetailVO getSessionDetail(Long sessionId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        QaSessionEntity session = requireOwnedSession(sessionId, currentUser.userId());
        return toDetailVO(session);
    }

    /** 重命名会话。 */
    @Transactional
    public QaSessionDetailVO renameSession(Long sessionId, UpdateQaSessionRequest request) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        QaSessionEntity session = requireOwnedSession(sessionId, currentUser.userId());
        String nextTitle = normalizeTitle(request);
        LocalDateTime now = LocalDateTime.now();
        int updatedRows = qaSessionMapper.updateTitle(session.getId(), currentUser.userId(), nextTitle, now);
        if (updatedRows != 1) {
            throw new BusinessException("重命名会话失败");
        }
        session.setTitle(nextTitle);
        session.setUpdatedAt(now);
        return toDetailVO(session);
    }

    /** 删除会话（级联删除记录）。 */
    @Transactional
    public void deleteSession(Long sessionId) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireBusinessUser();
        requireOwnedSession(sessionId, currentUser.userId());
        int deletedRows = qaSessionMapper.deleteByIdAndUserId(sessionId, currentUser.userId());
        if (deletedRows != 1) {
            throw new BusinessException("删除会话失败");
        }
    }

    /** 刷新会话最后消息时间。 */
    @Transactional
    public void touchLastMessageAt(Long sessionId, Long userId) {
        if (sessionId == null || sessionId <= 0 || userId == null || userId <= 0) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        qaSessionMapper.updateLastMessageAt(sessionId, userId, now);
    }

    /** 根据首条用户问题自动命名会话。 */
    @Transactional
    public void autoRenameSessionIfNeeded(Long userId, Long sessionId, String firstUserMessage) {
        if (userId == null || userId <= 0 || sessionId == null || sessionId <= 0) {
            return;
        }
        QaSessionEntity session = requireOwnedSession(sessionId, userId);
        if (!DEFAULT_SESSION_TITLE.equals(session.getTitle())) {
            return;
        }
        String generatedTitle = generateSessionTitle(firstUserMessage);
        if (generatedTitle == null || DEFAULT_SESSION_TITLE.equals(generatedTitle)) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        int updatedRows = qaSessionMapper.updateTitle(sessionId, userId, generatedTitle, now);
        if (updatedRows == 1) {
            session.setTitle(generatedTitle);
            session.setUpdatedAt(now);
        }
    }

    private QaSessionEntity requireOwnedSession(Long sessionId, Long userId) {
        if (sessionId == null || sessionId <= 0) {
            throw new BusinessException("sessionId 非法");
        }
        QaSessionEntity session = qaSessionMapper.selectByIdAndUserId(sessionId, userId);
        if (session == null) {
            throw new BusinessException("会话不存在");
        }
        return session;
    }

    private Long requireGroupId(Long groupId) {
        if (groupId == null || groupId <= 0) {
            throw new BusinessException("groupId 非法");
        }
        return groupId;
    }

    private String normalizeTitle(UpdateQaSessionRequest request) {
        if (request == null || request.title() == null) {
            throw new BusinessException("title 不能为空");
        }
        String title = request.title().trim().replaceAll("\\s+", " ");
        if (title.isEmpty()) {
            throw new BusinessException("title 不能为空");
        }
        if (title.length() > 255) {
            throw new BusinessException("title 长度不能超过 255");
        }
        return title;
    }

    private String generateSessionTitle(String firstUserMessage) {
        if (firstUserMessage == null) {
            return DEFAULT_SESSION_TITLE;
        }
        String normalized = firstUserMessage
                .replaceAll("\\s+", " ")
                .replace('\n', ' ')
                .trim();
        if (normalized.isEmpty()) {
            return DEFAULT_SESSION_TITLE;
        }
        int maxLength = 24;
        return normalized.length() <= maxLength ? normalized : normalized.substring(0, maxLength).trim();
    }

    private QaSessionEntity buildNewSession(Long userId, Long groupId) {
        LocalDateTime now = LocalDateTime.now();
        QaSessionEntity entity = new QaSessionEntity();
        entity.setUserId(userId);
        entity.setGroupId(groupId);
        entity.setTitle(DEFAULT_SESSION_TITLE);
        entity.setStatus(ACTIVE_STATUS);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);
        return entity;
    }

    private QaSessionListItemVO toListItemVO(QaSessionEntity entity) {
        return new QaSessionListItemVO(
                entity.getId(),
                entity.getTitle(),
                entity.getGroupId(),
                entity.getLastMessageAt()
        );
    }

    private QaSessionDetailVO toDetailVO(QaSessionEntity entity) {
        return new QaSessionDetailVO(
                entity.getId(),
                entity.getTitle(),
                entity.getStatus(),
                entity.getGroupId(),
                entity.getLastMessageAt(),
                entity.getCreatedAt()
        );
    }
}
