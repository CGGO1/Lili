package com.lili.rag.ocr.controller;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.ocr.mapper.OcrRecogTypeMapper;
import com.lili.rag.ocr.mapper.OcrTaskMapper;
import com.lili.rag.ocr.mapper.OcrTaskResultMapper;
import com.lili.rag.ocr.model.dto.OcrCorrectionRequest;
import com.lili.rag.ocr.model.dto.OcrRecognizeRequest;
import com.lili.rag.ocr.model.entity.OcrCorrectionEntity;
import com.lili.rag.ocr.model.entity.OcrRecogTypeEntity;
import com.lili.rag.ocr.model.entity.OcrTaskEntity;
import com.lili.rag.ocr.model.entity.OcrTaskResultEntity;
import com.lili.rag.ocr.model.vo.OcrRecognizeResponse;
import com.lili.rag.ocr.model.vo.OcrTaskVO;
import com.lili.rag.ocr.service.OcrConfigService;
import com.lili.rag.ocr.service.OcrCorrectionService;
import com.lili.rag.ocr.service.OcrRecognitionService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** OCR 识别接口。 */
@RestController
@RequestMapping("/api/ocr")
public class OcrController {

    private final OcrRecognitionService recognitionService;
    private final OcrCorrectionService correctionService;
    private final OcrConfigService configService;
    private final OcrRecogTypeMapper recogTypeMapper;
    private final OcrTaskMapper taskMapper;
    private final OcrTaskResultMapper taskResultMapper;
    private final CurrentUserService currentUserService;

    public OcrController(
            OcrRecognitionService recognitionService,
            OcrCorrectionService correctionService,
            OcrConfigService configService,
            OcrRecogTypeMapper recogTypeMapper,
            OcrTaskMapper taskMapper,
            OcrTaskResultMapper taskResultMapper,
            CurrentUserService currentUserService) {
        this.recognitionService = recognitionService;
        this.correctionService = correctionService;
        this.configService = configService;
        this.recogTypeMapper = recogTypeMapper;
        this.taskMapper = taskMapper;
        this.taskResultMapper = taskResultMapper;
        this.currentUserService = currentUserService;
    }

    /** 图片/文件识别。 */
    @PostMapping("/recognize")
    public OcrRecognizeResponse recognize(@Valid @RequestBody OcrRecognizeRequest request) {
        Long userId = currentUserService.getRequiredCurrentUser().userId();
        return recognitionService.recognize(request, userId);
    }

    /** 识别类型列表（供前端配置/选择）。 */
    @GetMapping("/types")
    public List<OcrRecogTypeEntity> listTypes() {
        return recogTypeMapper.selectEnabled();
    }

    /** 我的识别任务列表（最近 50 条）。 */
    @GetMapping("/tasks")
    public List<OcrTaskVO> listTasks() {
        Long userId = currentUserService.getRequiredCurrentUser().userId();
        List<OcrTaskEntity> tasks = taskMapper.selectByUserId(userId, 50);
        List<OcrTaskVO> result = new ArrayList<>();
        for (OcrTaskEntity task : tasks) {
            OcrTaskVO vo = toVO(task, null);
            result.add(vo);
        }
        return result;
    }

    /** 识别任务详情（含各模型结果）。 */
    @GetMapping("/tasks/{id}")
    public OcrTaskVO getTask(@PathVariable Long id) {
        Long userId = currentUserService.getRequiredCurrentUser().userId();
        OcrTaskEntity task = taskMapper.selectByIdAndUserId(id, userId);
        if (task == null) {
            throw new com.lili.rag.common.exception.BusinessException("任务不存在或无权访问");
        }
        return toVO(task, taskResultMapper.selectByTaskId(id));
    }

    /** 人工纠错（反馈闭环）。 */
    @PostMapping("/corrections")
    public Map<String, Object> saveCorrection(@Valid @RequestBody OcrCorrectionRequest request) {
        Long userId = currentUserService.getRequiredCurrentUser().userId();
        OcrCorrectionEntity saved = correctionService.save(request, userId);
        return Map.of(
                "id", saved.getId(),
                "taskId", saved.getTaskId(),
                "usedAsExample", saved.getUsedAsExample());
    }

    private OcrTaskVO toVO(OcrTaskEntity task, List<OcrTaskResultEntity> results) {
        OcrTaskVO vo = new OcrTaskVO();
        vo.setId(task.getId());
        vo.setTaskNo(task.getTaskNo());
        OcrRecogTypeEntity type = configService.getTypeById(task.getRecogTypeId());
        vo.setRecogTypeCode(type != null ? type.getTypeCode() : String.valueOf(task.getRecogTypeId()));
        vo.setTaskStatus(task.getTaskStatus());
        vo.setBestModelId(task.getBestModelId());
        vo.setBestModelName(task.getBestModelName());
        vo.setResultData(task.getResultData());
        vo.setQualityScore(task.getQualityScore());
        vo.setConfidence(task.getConfidence());
        vo.setJudgePassed(task.getJudgePassed());
        vo.setIssues(task.getIssues());
        vo.setErrorMessage(task.getErrorMessage());
        vo.setLatencyMs(task.getLatencyMs());
        vo.setCreatedAt(task.getCreatedAt());
        if (results != null) {
            vo.setResults(results.stream().map(r -> {
                OcrTaskVO.OcrTaskResultVO rvo = new OcrTaskVO.OcrTaskResultVO();
                rvo.setId(r.getId());
                rvo.setModelId(r.getModelId());
                rvo.setModelName(r.getModelName());
                rvo.setResultData(r.getResultData());
                rvo.setQualityScore(r.getQualityScore());
                rvo.setPassed(r.getPassed());
                rvo.setIssues(r.getIssues());
                rvo.setSuccess(r.getSuccess());
                rvo.setErrorMessage(r.getErrorMessage());
                rvo.setCostAmount(r.getCostAmount());
                rvo.setDurationMs(r.getDurationMs());
                return rvo;
            }).toList());
        }
        return vo;
    }
}
