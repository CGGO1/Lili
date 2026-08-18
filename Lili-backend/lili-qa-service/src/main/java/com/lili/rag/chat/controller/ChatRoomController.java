package com.lili.rag.chat.controller;

import com.lili.rag.chat.model.dto.SendChatMessageRequest;
import com.lili.rag.chat.model.vo.ChatMessageVO;
import com.lili.rag.chat.service.ChatRoomService;
import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.log.OperationLog;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 群组聊天室控制器，提供消息列表、发送、撤回与 SSE 消息流接口。
 */
@RestController
@RequestMapping("/api/groups/{groupId}/chat")
@OperationLog
public class ChatRoomController {

    private final ChatRoomService chatRoomService;

    public ChatRoomController(ChatRoomService chatRoomService) {
        this.chatRoomService = chatRoomService;
    }

    /** 查询聊天室历史消息（按时间升序），before 为分页游标（消息 ID）。 */
    @GetMapping("/messages")
    public ApiResponse<List<ChatMessageVO>> listMessages(
            @PathVariable Long groupId,
            @RequestParam(required = false) Long before,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return ApiResponse.success(chatRoomService.listMessages(groupId, before, limit));
    }

    /** 发送聊天室消息。 */
    @PostMapping("/messages")
    public ApiResponse<ChatMessageVO> sendMessage(
            @PathVariable Long groupId,
            @RequestBody SendChatMessageRequest request
    ) {
        return ApiResponse.success(chatRoomService.sendMessage(
                groupId, request.getContent(), request.getQuotedMessageId(),
                request.getImageUrls(), request.getMedia()));
    }

    /** 订阅聊天室消息流（SSE，text/event-stream）。 */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@PathVariable Long groupId) {
        return chatRoomService.subscribe(groupId);
    }

    /** 撤回消息（本人或群组所有者）。 */
    @DeleteMapping("/messages/{messageId}")
    public ApiResponse<Void> recallMessage(
            @PathVariable Long groupId,
            @PathVariable Long messageId
    ) {
        chatRoomService.recallMessage(groupId, messageId);
        return ApiResponse.success(null);
    }

    /** 标记消息已读（仅非发送者成员可上报），返回最新已读人数。 */
    @PostMapping("/messages/{messageId}/read")
    public ApiResponse<Integer> markRead(
            @PathVariable Long groupId,
            @PathVariable Long messageId
    ) {
        return ApiResponse.success(chatRoomService.markRead(groupId, messageId));
    }

    /** 查询某条消息的已读成员显示名列表。 */
    @GetMapping("/messages/{messageId}/read-members")
    public ApiResponse<List<String>> readMembers(
            @PathVariable Long groupId,
            @PathVariable Long messageId
    ) {
        return ApiResponse.success(chatRoomService.getReadMemberNames(groupId, messageId));
    }

    /** 标记群组中所有非本人发送的消息为已读（进入/切换聊天室时调用）。 */
    @PostMapping("/read-all")
    public ApiResponse<Void> markAllRead(@PathVariable Long groupId) {
        chatRoomService.markAllRead(groupId);
        return ApiResponse.success(null);
    }
}
