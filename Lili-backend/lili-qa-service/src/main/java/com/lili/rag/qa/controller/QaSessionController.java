package com.lili.rag.qa.controller;

import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.log.OperationLog;
import com.lili.rag.qa.model.dto.UpdateQaSessionRequest;
import com.lili.rag.qa.model.vo.QaRecordDetailVO;
import com.lili.rag.qa.model.vo.QaSessionDetailVO;
import com.lili.rag.qa.model.vo.QaSessionListItemVO;
import com.lili.rag.qa.service.QaRecordQueryService;
import com.lili.rag.qa.service.QaSessionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** QA 会话管理控制器。 */
@RestController
@RequestMapping("/api/qa/sessions")
@OperationLog
public class QaSessionController {

    private final QaSessionService qaSessionService;
    private final QaRecordQueryService qaRecordQueryService;

    public QaSessionController(QaSessionService qaSessionService,
                               QaRecordQueryService qaRecordQueryService) {
        this.qaSessionService = qaSessionService;
        this.qaRecordQueryService = qaRecordQueryService;
    }

    /** 创建新会话。 */
    @PostMapping
    public ApiResponse<QaSessionDetailVO> createSession(
            @RequestParam Long groupId
    ) {
        return ApiResponse.success(qaSessionService.createSession(groupId));
    }

    /** 获取当前用户的会话列表。 */
    @GetMapping
    public List<QaSessionListItemVO> listSessions() {
        return qaSessionService.listSessions();
    }

    /** 获取会话详情。 */
    @GetMapping("/{sessionId}")
    public QaSessionDetailVO getSessionDetail(
            @PathVariable Long sessionId
    ) {
        return qaSessionService.getSessionDetail(sessionId);
    }

    /** 获取会话下的全部问答记录（按时间升序），用于恢复多轮对话。 */
    @GetMapping("/{sessionId}/records")
    public List<QaRecordDetailVO> listSessionRecords(
            @PathVariable Long sessionId
    ) {
        qaSessionService.getSessionDetail(sessionId);
        return qaRecordQueryService.listBySession(sessionId);
    }

    /** 重命名会话。 */
    @PatchMapping("/{sessionId}")
    public ApiResponse<QaSessionDetailVO> updateSession(
            @PathVariable Long sessionId,
            @Valid @RequestBody UpdateQaSessionRequest request
    ) {
        return ApiResponse.success(qaSessionService.renameSession(sessionId, request));
    }

    /** 删除会话。 */
    @DeleteMapping("/{sessionId}")
    public ApiResponse<Void> deleteSession(
            @PathVariable Long sessionId
    ) {
        qaSessionService.deleteSession(sessionId);
        return ApiResponse.success(null);
    }
}
