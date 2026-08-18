package com.lili.rag.chat.service;

import com.lili.rag.assistant.support.ChatMedia;
import com.lili.rag.assistant.support.ChatMediaService;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.chat.mapper.ChatMessageMapper;
import com.lili.rag.chat.mapper.ChatReadReceiptMapper;
import com.lili.rag.chat.mapper.ChatRoomMapper;
import com.lili.rag.chat.model.dto.SendChatMessageRequest;
import com.lili.rag.chat.model.entity.ChatMessage;
import com.lili.rag.chat.model.entity.ChatRoom;
import com.lili.rag.chat.model.vo.ChatMessageVO;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.api.group.GroupAccessGateway;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 群组聊天室服务，提供消息列表、发送、撤回、已读回执与聊天室初始化能力。
 *
 * <p>聊天室成员直接复用群组成员（group_memberships），因此「建群自动拉人、退群自动退出」
 * 无需额外同步；AI 机器人「厘里」为虚拟参与者，通过 {@link ChatRoomBotService} 异步回复。</p>
 */
@Slf4j
@Service
public class ChatRoomService {

    private static final int MAX_CONTENT_LENGTH = 2000;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_IMAGE_COUNT = 8;

    private final ChatMessageMapper chatMessageMapper;
    private final ChatReadReceiptMapper chatReadReceiptMapper;
    private final ChatRoomMapper chatRoomMapper;
    private final GroupAccessGateway groupAccessGateway;
    private final CurrentUserService currentUserService;
    private final ChatRoomSseRegistry sseRegistry;
    private final ChatRoomBotService chatRoomBotService;
    private final ChatMediaService chatMediaService;
    private final ObjectMapper objectMapper;

    public ChatRoomService(
            ChatMessageMapper chatMessageMapper,
            ChatReadReceiptMapper chatReadReceiptMapper,
            ChatRoomMapper chatRoomMapper,
            GroupAccessGateway groupAccessGateway,
            CurrentUserService currentUserService,
            ChatRoomSseRegistry sseRegistry,
            ChatRoomBotService chatRoomBotService,
            ChatMediaService chatMediaService,
            ObjectMapper objectMapper
    ) {
        this.chatMessageMapper = chatMessageMapper;
        this.chatReadReceiptMapper = chatReadReceiptMapper;
        this.chatRoomMapper = chatRoomMapper;
        this.groupAccessGateway = groupAccessGateway;
        this.currentUserService = currentUserService;
        this.sseRegistry = sseRegistry;
        this.chatRoomBotService = chatRoomBotService;
        this.chatMediaService = chatMediaService;
        this.objectMapper = objectMapper;
    }

    /**
     * 群组建立后自动创建对应的聊天室（一对一）。已存在则幂等返回。
     */
    @Transactional
    public void ensureChatRoom(Long groupId, String groupName) {
        Long count = chatRoomMapper.selectCount(
                new LambdaQueryWrapper<ChatRoom>().eq(ChatRoom::getGroupId, groupId));
        if (count != null && count > 0) {
            return;
        }
        ChatRoom room = new ChatRoom();
        room.setGroupId(groupId);
        room.setName(groupName);
        room.setBotEnabled(true);
        room.setCreatedAt(LocalDateTime.now());
        room.setUpdatedAt(LocalDateTime.now());
        chatRoomMapper.insert(room);
        log.info("自动创建群组聊天室: groupId={}", groupId);
    }

    /** 查询聊天室消息（按时间升序），支持基于消息 ID 的向前分页。 */
    public List<ChatMessageVO> listMessages(Long groupId, Long beforeId, int limit) {
        groupAccessGateway.requireGroupReadable(groupId);
        int size = Math.max(1, Math.min(limit, MAX_PAGE_SIZE));
        LambdaQueryWrapper<ChatMessage> q = new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getGroupId, groupId)
                .eq(ChatMessage::getDeleted, false);
        if (beforeId != null) {
            q.lt(ChatMessage::getId, beforeId);
        }
        q.orderByDesc(ChatMessage::getId).last("LIMIT " + size);
        List<ChatMessage> messages = chatMessageMapper.selectList(q);
        Collections.reverse(messages);

        boolean groupOwner = groupAccessGateway.isGroupOwner(groupId);
        Long currentUserId = currentUserService.getRequiredCurrentUser().userId();

        // 批量查询已读人数，避免逐条查询
        Map<Long, Integer> readCountMap = new HashMap<>();
        if (!messages.isEmpty()) {
            List<Long> ids = messages.stream().map(ChatMessage::getId).toList();
            for (Map<String, Object> row : chatReadReceiptMapper.countGroupByMessageIds(ids)) {
                Number messageId = (Number) row.get("messageId");
                Number cnt = (Number) row.get("cnt");
                if (messageId != null && cnt != null) {
                    readCountMap.put(messageId.longValue(), cnt.intValue());
                }
            }
        }

        List<ChatMessageVO> result = new ArrayList<>(messages.size());
        for (ChatMessage m : messages) {
            result.add(toVO(m, currentUserId, groupOwner, readCountMap.getOrDefault(m.getId(), 0)));
        }
        return result;
    }

    /** 发送一条消息（成员可读写）。若内容 @ 了机器人「厘里」，异步触发其回复。 */
    public ChatMessageVO sendMessage(Long groupId, String content, Long quotedMessageId,
                                     List<String> imageUrls, List<ChatMedia> media) {
        groupAccessGateway.requireGroupReadable(groupId);
        String text = content == null ? "" : content.trim();
        if (!StringUtils.hasText(text) || text.length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException("消息内容不能为空且不能超过 " + MAX_CONTENT_LENGTH + " 字");
        }
        List<ChatMedia> safeMedia = normalizeMedia(media, imageUrls);
        CurrentUserService.CurrentUser user = currentUserService.getRequiredCurrentUser();
        boolean groupOwner = groupAccessGateway.isGroupOwner(groupId);

        ChatMessage message = new ChatMessage();
        message.setGroupId(groupId);
        message.setSenderType("USER");
        message.setSenderUserId(user.userId());
        message.setSenderCode(user.userCode());
        message.setSenderName(user.displayName());
        message.setContent(text);
        message.setImageUrls(toMediaJson(safeMedia));
        message.setDeleted(false);
        message.setCreatedAt(LocalDateTime.now());
        message.setUpdatedAt(LocalDateTime.now());

        // 填充引用内容快照（引用源被撤回/删除后仍可展示）
        if (quotedMessageId != null) {
            ChatMessage quoted = chatMessageMapper.selectById(quotedMessageId);
            if (quoted != null && groupId.equals(quoted.getGroupId()) && !Boolean.TRUE.equals(quoted.getDeleted())) {
                message.setQuotedMessageId(quotedMessageId);
                message.setQuotedContent(quoted.getContent());
                message.setQuotedSenderName(quoted.getSenderName());
            }
        }

        chatMessageMapper.insert(message);

        ChatMessageVO vo = toVO(message, user.userId(), groupOwner, 0);
        sseRegistry.broadcast(groupId, vo);

        if (ChatRoomBotService.isMentioned(text)) {
            chatRoomBotService.replyAsync(
                    groupId, user.userId(), ChatRoomBotService.stripMention(text), message.getId(), safeMedia);
        }
        return vo;
    }

    /** media empty fallback: treat legacy imageUrls as image media */
    private List<ChatMedia> normalizeMedia(List<ChatMedia> media, List<String> imageUrls) {
        List<ChatMedia> effective = media;
        if (effective == null || effective.isEmpty()) {
            if (imageUrls == null || imageUrls.isEmpty()) {
                return List.of();
            }
            effective = imageUrls.stream()
                    .filter(u -> u != null && !u.isBlank())
                    .map(u -> ChatMedia.image(u.trim()))
                    .toList();
        }
        if (effective.size() > MAX_IMAGE_COUNT) {
            throw new BusinessException("最多上传 " + MAX_IMAGE_COUNT + " 个媒体文件");
        }
        List<ChatMedia> validated = new ArrayList<>(effective.size());
        for (ChatMedia item : effective) {
            String url = item.url().trim();
            if (!url.startsWith("/api/files/") && !url.startsWith("data:")) {
                throw new BusinessException("不支持的媒体地址: " + url);
            }
            validated.add(new ChatMedia(item.kind(), url));
        }
        return chatMediaService.validateSingleKind(validated);
    }

    /** media list -> JSON string (for storage) */
    private String toMediaJson(List<ChatMedia> media) {
        if (media == null || media.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(media);
        } catch (JsonProcessingException exception) {
            throw new BusinessException("媒体地址序列化失败", exception);
        }
    }

    /** JSON string -> media list (backward compatible with legacy string arrays) */
    private List<ChatMedia> parseMedia(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            var node = objectMapper.readTree(json);
            if (node == null || !node.isArray()) {
                return List.of();
            }
            List<ChatMedia> result = new ArrayList<>();
            for (var item : node) {
                if (item.isTextual()) {
                    result.add(ChatMedia.image(item.asText()));
                } else if (item.isObject() && item.has("url")) {
                    String kind = item.hasNonNull("kind") ? item.get("kind").asText() : "image";
                    result.add(new ChatMedia(kind, item.get("url").asText()));
                }
            }
            return result;
        } catch (JsonProcessingException exception) {
            log.warn("解析聊天消息媒体地址失败: {}", json);
            return List.of();
        }
    }

    /** 撤回消息：仅消息发送者本人或群组所有者可操作。 */
    @Transactional
    public void recallMessage(Long groupId, Long messageId) {
        groupAccessGateway.requireGroupReadable(groupId);
        ChatMessage message = chatMessageMapper.selectById(messageId);
        if (message == null || !groupId.equals(message.getGroupId()) || Boolean.TRUE.equals(message.getDeleted())) {
            throw new BusinessException("消息不存在");
        }
        CurrentUserService.CurrentUser user = currentUserService.getRequiredCurrentUser();
        boolean isSender = message.getSenderUserId() != null && message.getSenderUserId().equals(user.userId());
        boolean groupOwner = groupAccessGateway.isGroupOwner(groupId);
        if (!isSender && !groupOwner) {
            throw new BusinessException("无权撤回该消息");
        }
        message.setDeleted(true);
        message.setUpdatedAt(LocalDateTime.now());
        chatMessageMapper.updateById(message);
        // 撤回后已读信息不再有意义，清理回执
        chatReadReceiptMapper.deleteByMessageId(messageId);
        sseRegistry.broadcast(groupId, toVO(message, user.userId(), groupOwner, 0));
    }

    /** 标记消息已读（仅非发送者成员可上报），返回最新已读人数并广播。 */
    @Transactional
    public int markRead(Long groupId, Long messageId) {
        groupAccessGateway.requireGroupReadable(groupId);
        ChatMessage message = chatMessageMapper.selectById(messageId);
        if (message == null || !groupId.equals(message.getGroupId()) || Boolean.TRUE.equals(message.getDeleted())) {
            throw new BusinessException("消息不存在");
        }
        CurrentUserService.CurrentUser user = currentUserService.getRequiredCurrentUser();
        // 发送者本人无需记录自己的已读
        if (message.getSenderUserId() != null && message.getSenderUserId().equals(user.userId())) {
            return chatReadReceiptMapper.countByMessageId(messageId);
        }
        chatReadReceiptMapper.insertIgnore(messageId, user.userId());
        int readCount = chatReadReceiptMapper.countByMessageId(messageId);
        sseRegistry.broadcastRead(groupId, messageId, readCount);
        return readCount;
    }

    /** 订阅聊天室消息流（SSE）。需为群组成员。 */
    public SseEmitter subscribe(Long groupId) {
        groupAccessGateway.requireGroupReadable(groupId);
        return sseRegistry.subscribe(groupId);
    }

    /** 查询某条消息的已读成员显示名列表（按已读时间升序）。 */
    public List<String> getReadMemberNames(Long groupId, Long messageId) {
        groupAccessGateway.requireGroupReadable(groupId);
        ChatMessage message = chatMessageMapper.selectById(messageId);
        if (message == null || !groupId.equals(message.getGroupId())) {
            throw new BusinessException("消息不存在");
        }
        return chatReadReceiptMapper.selectReadMemberNames(messageId);
    }

    /**
     * 查询当前用户在所有群组中的未读消息数。
     *
     * @return key: groupId, value: 未读条数（仅包含有未读的群组）
     */
    public Map<Long, Integer> countUnreadByGroup() {
        CurrentUserService.CurrentUser user = currentUserService.requireBusinessUser();
        List<Map<String, Object>> rows = chatReadReceiptMapper.countUnreadGroupByUserId(user.userId());
        Map<Long, Integer> result = new HashMap<>();
        for (Map<String, Object> row : rows) {
            Number groupId = (Number) row.get("groupId");
            Number cnt = (Number) row.get("cnt");
            if (groupId != null && cnt != null) {
                result.put(groupId.longValue(), cnt.intValue());
            }
        }
        return result;
    }

    /**
     * 将指定群组中所有非本人发送的未读消息标记为已读。
     * 用户进入聊天室或切换群组时调用。
     */
    @Transactional
    public void markAllRead(Long groupId) {
        groupAccessGateway.requireGroupReadable(groupId);
        CurrentUserService.CurrentUser user = currentUserService.getRequiredCurrentUser();
        chatReadReceiptMapper.insertAllUnreadByGroup(groupId, user.userId());
    }

    private ChatMessageVO toVO(ChatMessage m, Long currentUserId, boolean groupOwner, int readCount) {
        boolean isBot = "BOT".equals(m.getSenderType());
        boolean isOwn = !isBot && m.getSenderUserId() != null && m.getSenderUserId().equals(currentUserId);
        List<ChatMedia> media = parseMedia(m.getImageUrls());
        return new ChatMessageVO(
                m.getId(),
                m.getGroupId(),
                m.getSenderType(),
                m.getSenderUserId(),
                m.getSenderCode(),
                m.getSenderName(),
                m.getContent(),
                media.stream().filter(ChatMedia::isImage).map(ChatMedia::url).toList(),
                media,
                m.getQuotedMessageId(),
                m.getQuotedContent(),
                m.getQuotedSenderName(),
                Boolean.TRUE.equals(m.getDeleted()),
                m.getCreatedAt() == null ? null : m.getCreatedAt().toString(),
                isOwn,
                isOwn || groupOwner,
                isBot,
                readCount
        );
    }
}
