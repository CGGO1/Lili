package com.lili.rag.qa.model.dto;

import com.lili.rag.assistant.support.ChatMedia;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 知识问答请求 DTO。
 * <p>
 * 客户端提交问题时的入参，包含目标群组 ID 和用户问题文本。
 * 系统会在指定群组的知识库范围内检索并回答问题。
 * </p>
 */
public class AskQuestionRequest {

    /** 目标群组 ID，必填，必须为正整数，用于限定知识库检索范围 */
    @NotNull(message = "groupId 不能为空")
    @Positive(message = "groupId 非法")
    private Long groupId;

    /** 所属会话 ID，可选；不传时后端自动创建新会话 */
    @Positive(message = "sessionId 非法")
    private Long sessionId;

    /** 用户问题文本，必填，不能为空白，最大长度 2000 个字符 */
    @NotBlank(message = "问题不能为空")
    @Size(max = 2000, message = "问题长度不能超过 2000")
    private String question;

    /** 对话模型 ID，可选；不传时使用后端默认模型（glm-4.7-flash） */
    private String model;

    /**
     * 用户上传的图片地址列表（/api/files 代理 URL 或 base64 data URL），可选。
     * <p>携带后后端会切换视觉模型并附带图片内容理解。最多 8 张。</p>
     */
    @Size(max = 8, message = "最多上传 8 张图片")
    private List<String> imageUrls;

    /** 用户上传的媒体列表（图片/视频/文件，带类型），一次只能一种类型，最多 8 个 */
    @Size(max = 8, message = "最多上传 8 个媒体文件")
    private List<ChatMedia> media;

    public Long getGroupId() {
        return groupId;
    }

    public void setGroupId(Long groupId) {
        this.groupId = groupId;
    }

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long sessionId) {
        this.sessionId = sessionId;
    }

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public List<String> getImageUrls() {
        return imageUrls;
    }

    public void setImageUrls(List<String> imageUrls) {
        this.imageUrls = imageUrls;
    }

    public List<ChatMedia> getMedia() {
        return media;
    }

    public void setMedia(List<ChatMedia> media) {
        this.media = media;
    }
}
