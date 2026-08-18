package com.lili.rag.chat.service;

import com.lili.rag.chat.model.vo.ChatMessageVO;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 聊天室 SSE 广播注册表（内存态）。
 *
 * <p>按群组 ID 维护一组 {@link SseEmitter}，新消息产生时向该群组所有订阅者广播。
 * 选用 SSE 而非 WebSocket，是为了复用项目既有的 {@code SseEmitter} 范式、零新增依赖；
 * 群聊的「任一成员发言 → 广播给所有在线成员」由本注册表在服务端完成。</p>
 */
@Component
public class ChatRoomSseRegistry {

    private static final long SSE_TIMEOUT_MILLIS = 30L * 60 * 1000;

    private final Map<Long, CopyOnWriteArrayList<SseEmitter>> registrations = new ConcurrentHashMap<>();

    /** 订阅指定群组的聊天室消息流，返回绑定好生命周期回调的 SseEmitter。 */
    public SseEmitter subscribe(Long groupId) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MILLIS);
        registrations.computeIfAbsent(groupId, k -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> remove(groupId, emitter));
        emitter.onTimeout(() -> remove(groupId, emitter));
        emitter.onError(e -> remove(groupId, emitter));
        return emitter;
    }

    /** 向指定群组的所有订阅者广播一条消息。 */
    public void broadcast(Long groupId, ChatMessageVO message) {
        List<SseEmitter> emitters = registrations.get(groupId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("message").data(message));
            } catch (IOException e) {
                remove(groupId, emitter);
            }
        }
    }

    /** 广播「某条消息已读人数更新」事件，携带消息 ID 与最新已读人数。 */
    public void broadcastRead(Long groupId, Long messageId, int readCount) {
        List<SseEmitter> emitters = registrations.get(groupId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("messageId", messageId);
        payload.put("readCount", readCount);
        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event().name("read").data(payload));
            } catch (IOException e) {
                remove(groupId, emitter);
            }
        }
    }

    private void remove(Long groupId, SseEmitter emitter) {
        List<SseEmitter> emitters = registrations.get(groupId);
        if (emitters != null) {
            emitters.remove(emitter);
        }
    }
}
