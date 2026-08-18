package com.lili.rag.chat.controller;

import com.lili.rag.chat.config.ChatModelProperties;
import com.lili.rag.chat.service.ChatModelService;
import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.log.OperationLog;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 对话模型控制器。
 * <p>提供可用模型列表查询接口，供前端渲染模型选择器。</p>
 */
@RestController
@RequestMapping("/api/chat")
@OperationLog
public class ChatModelController {

    private final ChatModelService chatModelService;

    public ChatModelController(ChatModelService chatModelService) {
        this.chatModelService = chatModelService;
    }

    /**
     * 获取当前可用的对话模型列表及默认模型。
     *
     * @return 模型列表（id + label，按 yml 配置顺序）与默认模型 ID
     */
    @GetMapping("/models")
    public ApiResponse<ChatModelListVO> listModels() {
        return ApiResponse.success(new ChatModelListVO(
                chatModelService.getDefaultModel(),
                chatModelService.getAvailableModels()
        ));
    }

    /**
     * 模型列表响应体。
     *
     * @param defaultModel 默认模型 ID
     * @param models       可选模型列表
     */
    public record ChatModelListVO(
            String defaultModel,
            List<ChatModelProperties.ModelOption> models
    ) {
    }
}
