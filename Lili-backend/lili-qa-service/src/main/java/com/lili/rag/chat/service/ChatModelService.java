package com.lili.rag.chat.service;

import com.lili.rag.chat.config.ChatModelProperties;
import com.lili.rag.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 对话模型服务。
 * <p>
 * 提供可用模型列表、模型 ID 白名单校验、默认模型解析等能力，
 * 供问答（QA）和 AI 助手（Assistant）两条链路共用。
 * </p>
 */
@Service
public class ChatModelService {

    private static final Logger log = LoggerFactory.getLogger(ChatModelService.class);

    private final ChatModelProperties properties;
    private final Map<String, String> modelLabelMap;  // id → label

    public ChatModelService(ChatModelProperties properties) {
        this.properties = properties;
        this.modelLabelMap = properties.getAvailableModels().stream()
                .collect(Collectors.toMap(
                        ChatModelProperties.ModelOption::getId,
                        ChatModelProperties.ModelOption::getLabel,
                        (a, b) -> a
                ));
        log.info("已加载 {} 个可选对话模型，默认: {}",
                modelLabelMap.size(), properties.getDefaultModel());
    }

    /**
     * 获取所有可用模型列表（供前端选择器使用）。
     *
     * @return 模型选项列表，每个元素含 id 和 label
     */
    public List<ChatModelProperties.ModelOption> getAvailableModels() {
        return properties.getAvailableModels();
    }

    /**
     * 获取默认模型 ID。
     */
    public String getDefaultModel() {
        return properties.getDefaultModel();
    }

    /**
     * 获取视觉（多模态）模型 ID。
     * <p>用户上传图片时，必须路由到一个支持视觉输入的模型。
     * 但视觉模型也必须来自配置文件的 {@code lili.chat.available-models} 白名单，
     * <b>不允许使用白名单之外的任何模型</b>（即使代码里有默认值也不行）。</p>
     *
     * @return 配置文件中声明、且一定在白名单内的视觉模型 ID
     * @throws BusinessException 如果白名单中没有可用的视觉模型
     */
    public String resolveVisionModel() {
        String configured = properties.getVisionModel();
        if (configured != null && !configured.isBlank()) {
            String trimmed = configured.trim();
            if (!modelLabelMap.containsKey(trimmed)) {
                throw new BusinessException("视觉模型 " + trimmed
                        + " 不在配置文件的 available-models 白名单中，只允许使用配置文件里的模型。"
                        + " 可选模型: " + String.join(", ", modelLabelMap.keySet()));
            }
            return trimmed;
        }
        // 未显式配置 vision-model 时，从白名单中挑选第一个视觉模型（id 含 vl/vision）。
        String auto = properties.getAvailableModels().stream()
                .map(ChatModelProperties.ModelOption::getId)
                .filter(ChatModelService::isVisionModelId)
                .findFirst()
                .orElse(null);
        if (auto == null) {
            throw new BusinessException("配置文件的 available-models 中没有任何支持视觉输入的模型，"
                    + "请先在 lili.chat.available-models 加入一个视觉模型（如 glm-4.6v-flash），"
                    + "或在 lili.chat 下配置 vision-model 指向白名单内的某个模型。");
        }
        return auto;
    }

    /**
     * 判断模型 ID 是否属于独立视觉模型（智谱 GLM-4.6V-Flash）。
     * <p>视觉模型走独立的 endpoint 与 API Key，调用方需据此切换到专用 ChatClient / ChatModel；
     * 未配置视觉模型时返回 {@code false}，保证纯文本链路不受影响。</p>
     */
    public boolean isVisionModel(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            return false;
        }
        String trimmed = modelId.trim();
        try {
            return trimmed.equalsIgnoreCase(resolveVisionModel());
        } catch (BusinessException exception) {
            return false;
        }
    }

    /**
     * 判断模型 ID 是否为视觉（多模态）模型（按命名约定粗判：含 vl / vision）。
     */
    private static boolean isVisionModelId(String id) {
        if (id == null) {
            return false;
        }
        String lower = id.toLowerCase();
        return lower.contains("vl") || lower.contains("vision");
    }

    /**
     * 解析实际使用的模型 ID：前端传了就用前端的，否则返回默认值。
     * <p>
     * 同时校验模型 ID 是否在白名单内，防止传入非法值调用 API。
     * </p>
     *
     * @param requestedModel 前端传来的模型 ID（可为 null 或空）
     * @return 解析后的有效模型 ID
     * @throws BusinessException 如果模型 ID 不在白名单中
     */
    public String resolveModel(String requestedModel) {
        if (requestedModel == null || requestedModel.isBlank()) {
            return properties.getDefaultModel();
        }
        String trimmed = requestedModel.trim();
        if (!modelLabelMap.containsKey(trimmed)) {
            throw new BusinessException("不支持的对话模型: " + trimmed +
                    "，可选模型: " + String.join(", ", modelLabelMap.keySet()));
        }
        return trimmed;
    }

    /**
     * 获取模型的显示名称。
     *
     * @param modelId 模型 ID
     * @return 显示名，未知模型返回 modelId 本身
     */
    public String getModelLabel(String modelId) {
        return modelLabelMap.getOrDefault(modelId, modelId);
    }
}
