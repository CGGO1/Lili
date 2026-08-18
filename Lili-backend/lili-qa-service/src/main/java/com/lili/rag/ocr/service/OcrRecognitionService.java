package com.lili.rag.ocr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.metrics.collector.LlmUsageCollector;
import com.lili.rag.metrics.model.dto.LlmUsageRecordDTO;
import com.lili.rag.ocr.adapter.OcrImageSupport;
import com.lili.rag.ocr.adapter.OcrModelAdapterFactory;
import com.lili.rag.ocr.adapter.OcrModelResult;
import com.lili.rag.ocr.adapter.OcrVisionModelAdapter;
import com.lili.rag.ocr.config.OcrProperties;
import com.lili.rag.ocr.mapper.OcrTaskMapper;
import com.lili.rag.ocr.mapper.OcrTaskResultMapper;
import com.lili.rag.ocr.model.dto.OcrRecognizeRequest;
import com.lili.rag.ocr.model.entity.OcrFieldDefEntity;
import com.lili.rag.ocr.model.entity.OcrPromptTemplateEntity;
import com.lili.rag.ocr.model.entity.OcrRecogTypeEntity;
import com.lili.rag.ocr.model.entity.OcrSchemaEntity;
import com.lili.rag.ocr.model.entity.OcrTaskEntity;
import com.lili.rag.ocr.model.entity.OcrTaskResultEntity;
import com.lili.rag.ocr.model.vo.OcrRecognizeResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * OCR 识别引擎：
 * 配置解析 → Prompt 组装 → 多模型并行识别 → 真实校验评分 → 最优选择
 * → LLM 二次裁判 → 任务/结果/用量落库。
 */
@Service
public class OcrRecognitionService {

    private static final Logger log = LoggerFactory.getLogger(OcrRecognitionService.class);

    /** 单次识别最多上传的文件数（与 AI 助手一致）。 */
    private static final int MAX_INPUTS = 8;

    /** 支持的文档扩展名（图片走 image 类型，这里约束 file 类型）。 */
    private static final Set<String> SUPPORTED_FILE_EXT = Set.of(
            ".pdf", ".txt", ".md", ".csv", ".json",
            ".xls", ".xlsx", ".doc", ".docx", ".ppt", ".pptx");

    private final OcrConfigService configService;
    private final OcrPromptBuilder promptBuilder;
    private final OcrFieldValidator fieldValidator;
    private final OcrScoringService scoringService;
    private final OcrJudgeService judgeService;
    private final OcrModelAdapterFactory adapterFactory;
    private final OcrImageSupport imageSupport;
    private final OcrProperties properties;
    private final ExecutorService recognitionExecutor;
    private final OcrTaskMapper taskMapper;
    private final OcrTaskResultMapper taskResultMapper;
    private final LlmUsageCollector llmUsageCollector;
    private final ObjectMapper objectMapper;

    public OcrRecognitionService(
            OcrConfigService configService,
            OcrPromptBuilder promptBuilder,
            OcrFieldValidator fieldValidator,
            OcrScoringService scoringService,
            OcrJudgeService judgeService,
            OcrModelAdapterFactory adapterFactory,
            OcrImageSupport imageSupport,
            OcrProperties properties,
            ExecutorService ocrRecognitionExecutor,
            OcrTaskMapper taskMapper,
            OcrTaskResultMapper taskResultMapper,
            LlmUsageCollector llmUsageCollector,
            ObjectMapper objectMapper) {
        this.configService = configService;
        this.promptBuilder = promptBuilder;
        this.fieldValidator = fieldValidator;
        this.scoringService = scoringService;
        this.judgeService = judgeService;
        this.adapterFactory = adapterFactory;
        this.imageSupport = imageSupport;
        this.properties = properties;
        this.recognitionExecutor = ocrRecognitionExecutor;
        this.taskMapper = taskMapper;
        this.taskResultMapper = taskResultMapper;
        this.llmUsageCollector = llmUsageCollector;
        this.objectMapper = objectMapper;
    }

    /** 模型结果 + 校验评分。 */
    private record ScoredResult(
            OcrModelResult model,
            OcrFieldValidator.ValidationResult validation,
            int score,
            boolean passed) {
    }

    public OcrRecognizeResponse recognize(OcrRecognizeRequest request, Long userId) {
        long start = System.currentTimeMillis();

        OcrRecogTypeEntity type = configService.resolveType(request.getRecogTypeCode());
        OcrSchemaEntity schema = configService.resolveSchema(type, request.getSchemaCode());
        OcrPromptTemplateEntity template = configService.resolvePromptTemplate(type, request.getPromptTemplateId());
        List<OcrFieldDefEntity> fields = configService.resolveFieldDefs(type.getId());
        List<ChatMedia> media = resolveInputs(request);
        String prompt = promptBuilder.build(template, schema, fields);

        List<OcrVisionModelAdapter> adapters = adapterFactory.buildEnabledAdapters(request.getModelIds());
        if (adapters.isEmpty()) {
            throw new BusinessException("没有可用的 OCR 视觉模型（请检查 lili.ocr.models 配置）");
        }

        OcrTaskEntity task = createTask(type, schema, template, request, userId);
        try {
            List<OcrModelResult> results = recognizeParallel(adapters, media, prompt);
            if (results.isEmpty()) {
                throw new BusinessException("所有模型识别均失败或超时");
            }

            List<ScoredResult> scoredResults = new ArrayList<>();
            for (OcrModelResult modelResult : results) {
                if (modelResult.isSuccess() && modelResult.getResultJson() != null
                        && !modelResult.getResultJson().isBlank()) {
                    OcrFieldValidator.ValidationResult validation =
                            fieldValidator.validate(modelResult.getResultJson(), fields);
                    int score = scoringService.score(validation, modelResult.getConfidence());
                    scoredResults.add(new ScoredResult(modelResult, validation, score, scoringService.passed(score)));
                } else {
                    scoredResults.add(new ScoredResult(modelResult, null, 0, false));
                }
            }

            ScoredResult best = selectBest(scoredResults);
            OcrJudgeService.JudgeOutcome judge = null;
            if (best != null && best.passed()) {
                judge = judgeService.judge(media, best.model(), best.score(), adapters.get(0), properties);
            }

            persistTask(task, scoredResults, best, judge, System.currentTimeMillis() - start);
            recordUsage(scoredResults, request.getGroupId(), userId);
            return buildResponse(task, scoredResults, best, judge, System.currentTimeMillis() - start);
        } catch (Exception e) {
            log.error("OCR 识别失败: {}", e.getMessage(), e);
            task.setTaskStatus("FAILED");
            task.setErrorMessage(e.getMessage());
            task.setLatencyMs(System.currentTimeMillis() - start);
            task.setUpdatedAt(LocalDateTime.now());
            taskMapper.update(task);
            throw new BusinessException("OCR 识别失败: " + e.getMessage());
        }
    }

    private List<OcrModelResult> recognizeParallel(
            List<OcrVisionModelAdapter> adapters,
            List<ChatMedia> media,
            String prompt) {
        int timeoutSeconds = properties.getExecutor().getTimeoutSeconds();
        List<Future<OcrModelResult>> futures = new ArrayList<>();
        for (OcrVisionModelAdapter adapter : adapters) {
            futures.add(recognitionExecutor.submit(() ->
                    adapter.recognize(media, prompt, maxTokens(adapter))));
        }
        List<OcrModelResult> results = new ArrayList<>();
        for (Future<OcrModelResult> future : futures) {
            try {
                OcrModelResult result = future.get(timeoutSeconds, TimeUnit.SECONDS);
                if (result != null) {
                    results.add(result);
                }
            } catch (TimeoutException e) {
                future.cancel(true);
                log.warn("OCR 模型识别超时，已取消");
            } catch (ExecutionException e) {
                log.warn("OCR 模型识别异常: {}", e.getCause() != null ? e.getCause().getMessage() : e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("OCR 模型识别被中断");
            }
        }
        return results;
    }

    private int maxTokens(OcrVisionModelAdapter adapter) {
        return properties.getModels().stream()
                .filter(m -> m.getId().equals(adapter.modelId()))
                .findFirst()
                .map(m -> m.getMaxTokens() == null ? 8192 : m.getMaxTokens())
                .orElse(8192);
    }

    /**
     * 将请求中的图片与文件统一解析为 {@link ChatMedia} 列表（复用 AI 助手的媒体解析链路，
     * 支持图片、PDF、Word、Excel、PPT、TXT/CSV/JSON/MD）。
     */
    private List<ChatMedia> resolveInputs(OcrRecognizeRequest request) {
        List<ChatMedia> media = new ArrayList<>();

        if (request.getImages() != null) {
            for (String url : request.getImages()) {
                if (url != null && !url.isBlank()) {
                    media.add(ChatMedia.image(url.trim()));
                }
            }
        }

        if (request.getFiles() != null) {
            for (OcrRecognizeRequest.OcrInputFile f : request.getFiles()) {
                if (f == null || f.getUrl() == null || f.getUrl().isBlank()) {
                    continue;
                }
                String kind = (f.getKind() == null ? "image" : f.getKind().trim().toLowerCase(Locale.ROOT));
                if (!"image".equals(kind) && !"file".equals(kind)) {
                    kind = "file";
                }
                if ("file".equals(kind)) {
                    assertSupportedFile(f);
                }
                media.add(new ChatMedia(kind, f.getUrl().trim()));
            }
        }

        if (media.isEmpty()) {
            throw new BusinessException("请至少上传一个图片/文件（图片、PDF、Word、Excel 等）");
        }
        if (media.size() > MAX_INPUTS) {
            throw new BusinessException("单次最多识别 " + MAX_INPUTS + " 个文件");
        }

        // 智谱 GLM-4.6V-Flash 无法在同一请求中混合图片/文件，强制单一种类。
        String firstKind = media.get(0).kind();
        for (ChatMedia m : media) {
            if (!firstKind.equals(m.kind())) {
                throw new BusinessException("一次只能上传图片或文件中的一种，不能混合上传");
            }
        }
        return media;
    }

    /** 校验 file 类型文件是否为支持的扩展名/MIME，避免无意义的上传消耗。 */
    private void assertSupportedFile(OcrRecognizeRequest.OcrInputFile f) {
        String url = f.getUrl().toLowerCase(Locale.ROOT);
        for (String ext : SUPPORTED_FILE_EXT) {
            if (url.endsWith(ext)) {
                return;
            }
        }
        if (f.getMimeType() != null) {
            String mime = f.getMimeType().toLowerCase(Locale.ROOT);
            if (mime.equals("application/pdf")
                    || mime.startsWith("text/")
                    || mime.equals("application/json")
                    || mime.contains("msword") || mime.contains("officedocument")) {
                return;
            }
        }
        String name = f.getName() != null ? f.getName() : f.getUrl();
        throw new BusinessException("暂不支持的文件类型：" + name
                + "（OCR 识别支持图片、PDF、Word、Excel、PPT、TXT/CSV/JSON/MD）");
    }

    private ScoredResult selectBest(List<ScoredResult> scoredResults) {
        ScoredResult best = null;
        for (ScoredResult candidate : scoredResults) {
            if (best == null || better(candidate, best)) {
                best = candidate;
            }
        }
        return best;
    }

    private boolean better(ScoredResult candidate, ScoredResult current) {
        int cScore = candidate.score();
        int tScore = current.score();
        if (cScore != tScore) {
            return cScore > tScore;
        }
        BigDecimal cCost = candidate.model().getCostAmount() == null
                ? BigDecimal.ZERO : candidate.model().getCostAmount();
        BigDecimal tCost = current.model().getCostAmount() == null
                ? BigDecimal.ZERO : current.model().getCostAmount();
        int costCmp = cCost.compareTo(tCost);
        if (costCmp != 0) {
            return costCmp < 0;
        }
        return candidate.model().getDurationMs() < current.model().getDurationMs();
    }

    private OcrTaskEntity createTask(
            OcrRecogTypeEntity type,
            OcrSchemaEntity schema,
            OcrPromptTemplateEntity template,
            OcrRecognizeRequest request,
            Long userId) {
        OcrTaskEntity task = new OcrTaskEntity();
        task.setTaskNo("OCR" + System.currentTimeMillis()
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        task.setUserId(userId);
        task.setGroupId(request.getGroupId());
        task.setRecogTypeId(type.getId());
        task.setSchemaId(schema != null ? schema.getId() : null);
        task.setPromptTemplateId(template != null ? template.getId() : null);
        try {
            List<String> refs = new ArrayList<>();
            if (request.getImages() != null) {
                refs.addAll(request.getImages());
            }
            if (request.getFiles() != null) {
                request.getFiles().forEach(f -> {
                    if (f != null && f.getUrl() != null && !f.getUrl().isBlank()) {
                        refs.add(f.getUrl());
                    }
                });
            }
            task.setImageRefs(objectMapper.writeValueAsString(refs));
        } catch (Exception e) {
            task.setImageRefs("[]");
        }
        task.setTaskStatus("PROCESSING");
        task.setPromptTokens(0);
        task.setCompletionTokens(0);
        task.setTotalTokens(0);
        task.setCostAmount(BigDecimal.ZERO);
        task.setLatencyMs(0L);
        task.setCreatedAt(LocalDateTime.now());
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.insert(task);
        return task;
    }

    private void persistTask(
            OcrTaskEntity task,
            List<ScoredResult> scoredResults,
            ScoredResult best,
            OcrJudgeService.JudgeOutcome judge,
            long durationMs) {
        boolean success = best != null && best.passed();
        task.setTaskStatus(success ? "SUCCESS" : "FAILED");
        task.setLatencyMs(durationMs);

        if (best != null) {
            task.setBestModelId(best.model().getModelId());
            task.setBestModelName(best.model().getModelName());
            task.setResultData(best.model().getResultJson());
            task.setQualityScore(judge != null ? judge.finalScore() : best.score());
            task.setConfidence(best.model().getConfidence());
            if (best.validation() != null) {
                task.setIssues(toJson(best.validation().issues()));
            }
            task.setPromptTokens(best.model().getPromptTokens());
            task.setCompletionTokens(best.model().getCompletionTokens());
            task.setTotalTokens(best.model().getTotalTokens());
            task.setCostAmount(best.model().getCostAmount());
        }
        if (judge != null) {
            task.setJudgePassed(judge.passed());
            task.setJudgeDetail(judge.detail());
        }
        if (!success) {
            task.setErrorMessage(best == null
                    ? "没有可用的识别结果"
                    : "最优结果未通过质量校验（评分 " + best.score() + "，及格线 " + properties.getPassScore() + "）");
        }
        task.setUpdatedAt(LocalDateTime.now());
        taskMapper.update(task);

        List<OcrTaskResultEntity> resultEntities = new ArrayList<>();
        for (ScoredResult scored : scoredResults) {
            OcrTaskResultEntity entity = new OcrTaskResultEntity();
            entity.setTaskId(task.getId());
            entity.setModelId(scored.model().getModelId());
            entity.setModelName(scored.model().getModelName());
            entity.setResultData(scored.model().getResultJson());
            entity.setQualityScore(scored.score());
            entity.setPassed(scored.passed());
            if (scored.validation() != null) {
                entity.setIssues(toJson(scored.validation().issues()));
            }
            entity.setPromptTokens(scored.model().getPromptTokens());
            entity.setCompletionTokens(scored.model().getCompletionTokens());
            entity.setTotalTokens(scored.model().getTotalTokens());
            entity.setCostAmount(scored.model().getCostAmount());
            entity.setDurationMs(scored.model().getDurationMs());
            entity.setSuccess(scored.model().isSuccess());
            entity.setErrorMessage(scored.model().getErrorMessage());
            entity.setCreatedAt(LocalDateTime.now());
            resultEntities.add(entity);
        }
        if (!resultEntities.isEmpty()) {
            taskResultMapper.batchInsert(resultEntities);
        }
    }

    private void recordUsage(List<ScoredResult> scoredResults, Long groupId, Long userId) {
        for (ScoredResult scored : scoredResults) {
            OcrModelResult model = scored.model();
            LlmUsageRecordDTO dto = LlmUsageRecordDTO.builder()
                    .userId(userId)
                    .groupId(groupId)
                    .module("OCR")
                    .endpoint("ocr/recognize")
                    .promptTokens(model.getPromptTokens())
                    .completionTokens(model.getCompletionTokens())
                    .totalTokens(model.getTotalTokens())
                    .costAmount(model.getCostAmount())
                    .latencyMs(model.getDurationMs())
                    .success(model.isSuccess())
                    .errorMessage(model.getErrorMessage())
                    .modelName(model.getModelName())
                    .build();
            llmUsageCollector.record(dto);
        }
    }

    private OcrRecognizeResponse buildResponse(
            OcrTaskEntity task,
            List<ScoredResult> scoredResults,
            ScoredResult best,
            OcrJudgeService.JudgeOutcome judge,
            long durationMs) {
        OcrRecognizeResponse response = new OcrRecognizeResponse();
        response.setTaskId(task.getId());
        response.setTaskNo(task.getTaskNo());
        response.setSuccess(best != null && best.passed());
        response.setQualityScore(judge != null ? judge.finalScore() : (best != null ? best.score() : 0));
        response.setConfidence(best != null ? best.model().getConfidence() : null);
        response.setJudgePassed(judge != null ? judge.passed() : null);
        response.setTotalDurationMs(durationMs);

        if (best != null) {
            OcrRecognizeResponse.BestResult bestResult = new OcrRecognizeResponse.BestResult();
            bestResult.setModelId(best.model().getModelId());
            bestResult.setModelName(best.model().getModelName());
            bestResult.setQualityScore(best.score());
            bestResult.setPassed(best.passed());
            bestResult.setData(parseJson(best.model().getResultJson()));
            if (best.validation() != null) {
                bestResult.setIssues(best.validation().issues().stream()
                        .map(i -> new OcrRecognizeResponse.Issue(i.field(), i.code(), i.message()))
                        .toList());
            }
            response.setBestResult(bestResult);
        }

        response.setAllResults(scoredResults.stream().map(scored -> {
            OcrRecognizeResponse.ModelResultSummary summary = new OcrRecognizeResponse.ModelResultSummary();
            summary.setModelId(scored.model().getModelId());
            summary.setModelName(scored.model().getModelName());
            summary.setQualityScore(scored.score());
            summary.setPassed(scored.passed());
            summary.setSuccess(scored.model().isSuccess());
            summary.setCostAmount(scored.model().getCostAmount());
            summary.setDurationMs(scored.model().getDurationMs());
            summary.setErrorMessage(scored.model().getErrorMessage());
            return summary;
        }).toList());

        if (best == null) {
            response.setErrorMessage("没有可用的识别结果");
        } else if (!best.passed()) {
            response.setErrorMessage("最优结果未通过质量校验（评分 " + best.score() + "，及格线 "
                    + properties.getPassScore() + "）");
        }
        return response;
    }

    private JsonNode parseJson(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "[]";
        }
    }
}
