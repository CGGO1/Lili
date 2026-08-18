package com.lili.rag.chat.controller;

import com.lili.rag.chat.service.ChatRoomService;
import com.lili.rag.common.api.ApiResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 聊天室未读消息统计控制器，提供跨群组的未读数汇总。
 */
@RestController
@RequestMapping("/api/chat")
public class ChatUnreadController {

    private final ChatRoomService chatRoomService;

    public ChatUnreadController(ChatRoomService chatRoomService) {
        this.chatRoomService = chatRoomService;
    }

    /**
     * 查询当前用户每个群组的未读消息数。
     *
     * @return key 为 groupId，value 为未读条数；仅包含有未读消息的群组
     */
    @GetMapping("/unread")
    public ApiResponse<Map<Long, Integer>> unread() {
        return ApiResponse.success(chatRoomService.countUnreadByGroup());
    }
}
