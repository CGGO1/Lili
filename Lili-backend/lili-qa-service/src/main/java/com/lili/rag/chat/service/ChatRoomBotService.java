package com.lili.rag.chat.service;

import com.lili.rag.assistant.agent.AssistantAgentFacade;
import com.lili.rag.assistant.model.enums.AssistantToolMode;
import com.lili.rag.assistant.model.vo.chat.AssistantAgentResult;
import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.assistant.support.UnsupportedCapabilityGuard;
import com.lili.rag.chat.mapper.ChatMessageMapper;
import com.lili.rag.chat.model.entity.ChatMessage;
import com.lili.rag.chat.model.vo.ChatMessageVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 聊天室 AI 机器人「厘里」服务。
 *
 * <p>当群成员在消息中 @ 厘里 时，{@link ChatRoomService} 会异步调用本服务。
 * 机器人复用助手 Agent（{@link AssistantAgentFacade}）并以 {@code KB_SEARCH} 模式作答：
 * 需要知识库内容时自动检索群组知识库，否则以通用大模型能力正常聊天，从而同时满足
 * 「知识库问答」与「普通 AI 聊天」两种诉求。</p>
 */
@Slf4j
@Service
public class ChatRoomBotService {

    /** 机器人显示名 */
    public static final String BOT_NAME = "厘里";

    /** 机器人账号标识 */
    public static final String BOT_CODE = "lili-bot";

    /** 机器人虚拟用户 ID（非真实用户，仅作占位/区分） */
    public static final Long BOT_USER_ID = -1L;

    /** 机器人对话使用的合成会话 ID，避免污染真实助手会话数据 */
    private static final Long BOT_SESSION_ID = -1L;

    /** 注入模型上下文的最近对话条数上限（按消息数，非轮数） */
    private static final int HISTORY_LIMIT = 20;

    private final AssistantAgentFacade assistantAgentFacade;
    private final ChatMessageMapper chatMessageMapper;
    private final ChatRoomSseRegistry sseRegistry;
    private final ChatMediaService chatMediaService;
    private final UnsupportedCapabilityGuard capabilityGuard;
    private final ObjectMapper objectMapper;

    public ChatRoomBotService(
            AssistantAgentFacade assistantAgentFacade,
            ChatMessageMapper chatMessageMapper,
            ChatRoomSseRegistry sseRegistry,
            ChatMediaService chatMediaService,
            UnsupportedCapabilityGuard capabilityGuard,
            ObjectMapper objectMapper
    ) {
        this.assistantAgentFacade = assistantAgentFacade;
        this.chatMessageMapper = chatMessageMapper;
        this.sseRegistry = sseRegistry;
        this.chatMediaService = chatMediaService;
        this.capabilityGuard = capabilityGuard;
        this.objectMapper = objectMapper;
    }

    /** 判断文本是否 @ 了机器人。 */
    public static boolean isMentioned(String text) {
        return text != null && text.contains("@" + BOT_NAME);
    }

    /** 去除 @厘里 提及，返回用于提问的纯净文本。 */
    public static String stripMention(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("@" + BOT_NAME, "").replaceAll("\\s+", " ").trim();
    }

    /** 异步生成机器人回复并持久化、广播。 */
    @Async
    public void replyAsync(Long groupId, Long triggerUserId, String rawQuestion, Long quotedMessageId,
                           List<ChatMedia> media) {
        String question = (rawQuestion == null || rawQuestion.isBlank()) ? "你好" : rawQuestion;
        try {
            // 模型不支持的能力（生成图片/视频/音频等）：直接回复固定话术，不调用模型
            if (capabilityGuard.isUnsupportedRequest(question)) {
                persistAndBroadcast(groupId, UnsupportedCapabilityGuard.DEFAULT_REPLY, quotedMessageId);
                return;
            }
            // 加载本群组最近的多轮对话作为上下文，让机器人具备"记忆"，能理解后续追问。
            List<Message> history = loadGroupHistory(groupId, quotedMessageId);
            UserMessage userMessage = chatMediaService.buildUserMessage(question, media);
            AssistantAgentResult result = assistantAgentFacade.chatWithHistory(
                    triggerUserId, BOT_SESSION_ID, AssistantToolMode.KB_SEARCH, groupId,
                    history, userMessage, null);
            String answer = result.reply();
            if (answer == null || answer.isBlank()) {
                answer = "抱歉，我暂时无法回答这个问题。";
            }
            persistAndBroadcast(groupId, answer, quotedMessageId);
        } catch (Exception e) {
            log.error("聊天室机器人(厘里)回复失败: groupId={}", groupId, e);
            persistAndBroadcast(groupId, "抱歉，我暂时无法回答（" + safeMessage(e) + "）", quotedMessageId);
        }
    }

    /**
     * 加载群组聊天室最近的多轮对话，作为机器人作答的上下文。
     * <p>只取未撤回的消息，按时间升序排列；排除触发本轮回复的消息本身（其文本已作为当前问题单独提交）。
     * USER 消息转为 {@link UserMessage}，BOT 消息转为 {@link AssistantMessage}，从而让模型看到连续对话。</p>
     *
     * @param groupId           群组 ID
     * @param excludeMessageId  触发消息 ID（从历史中排除），可为 {@code null}
     * @return 历史消息列表（时间升序），最多 {@value #HISTORY_LIMIT} 条
     */
    private List<Message> loadGroupHistory(Long groupId, Long excludeMessageId) {
        LambdaQueryWrapper<ChatMessage> query = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getGroupId, groupId)
                .eq(ChatMessage::getDeleted, false);
        if (excludeMessageId != null) {
            query.lt(ChatMessage::getId, excludeMessageId);
        }
        query.orderByDesc(ChatMessage::getId).last("LIMIT " + HISTORY_LIMIT);
        List<ChatMessage> rows = chatMessageMapper.selectList(query);
        // 查询是倒序，这里翻转为时间升序，保证对话顺序正确。
        Collections.reverse(rows);
        List<Message> history = new ArrayList<>();
        for (ChatMessage row : rows) {
            if (row.getContent() == null || row.getContent().isBlank()) {
                continue;
            }
            if ("USER".equals(row.getSenderType())) {
                // 历史上下文只保留文本，避免把历史图片反复编码为 image_url 导致 token 爆炸。
                // 本轮用户上传的图片会通过 currentUserMessage 单独提交给模型。
                history.add(chatMediaService.buildUserMessage(
                        stripMention(row.getContent()), List.of()));
            } else if ("BOT".equals(row.getSenderType())) {
                history.add(new AssistantMessage(row.getContent()));
            }
        }
        return history;
    }

    /** 解析存储的图片 URL JSON 字符串 */
    private List<String> parseImageUrls(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, objectMapper.getTypeFactory()
                    .constructCollectionType(List.class, String.class));
        } catch (Exception exception) {
            log.warn("解析聊天历史图片地址失败: {}", json);
            return List.of();
        }
    }

    private void persistAndBroadcast(Long groupId, String answer, Long quotedMessageId) {
        ChatMessage message = new ChatMessage();
        message.setGroupId(groupId);
        message.setSenderType("BOT");
        message.setSenderUserId(BOT_USER_ID);
        message.setSenderCode(BOT_CODE);
        message.setSenderName(BOT_NAME);
        message.setContent(answer);
        message.setQuotedMessageId(quotedMessageId);
        message.setDeleted(false);
        message.setCreatedAt(LocalDateTime.now());
        message.setUpdatedAt(LocalDateTime.now());
        chatMessageMapper.insert(message);

        ChatMessageVO vo = new ChatMessageVO(
                message.getId(), message.getGroupId(), message.getSenderType(), message.getSenderUserId(),
                message.getSenderCode(), message.getSenderName(), message.getContent(), List.of(), List.of(),
                message.getQuotedMessageId(),
                message.getQuotedContent(), message.getQuotedSenderName(), false, message.getCreatedAt().toString(),
                false, false, true, 0);
        sseRegistry.broadcast(groupId, vo);
    }

    private String safeMessage(Exception e) {
        String m = e.getMessage();
        if (m == null) {
            return "未知错误";
        }
        return m.length() > 60 ? m.substring(0, 60) : m;
    }
}
