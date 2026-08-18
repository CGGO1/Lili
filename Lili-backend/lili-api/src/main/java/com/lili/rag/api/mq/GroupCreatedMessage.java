package com.lili.rag.api.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/**
 * 群组创建事件。
 * <p>
 * 单体时代 {@code GroupManagementService} 在创建群组的同一事务里直接调用 qa 模块的
 * {@code ChatRoomService#ensureChatRoom}，为新群组开出聊天室。
 * 拆分后若改为同步 Feign，qa-service 抖动就会让「建群」整体失败——
 * 而聊天室只是群组的附属设施，不该拥有否决建群的权力。
 * </p>
 * <p>
 * 因此改为广播事件：identity 事务提交后发布，qa 幂等消费并补建聊天室。
 * {@code ensureChatRoom} 本身就是「存在即跳过」的语义，天然可重复投递。
 * </p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GroupCreatedMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 新建的群组 ID */
    private Long groupId;

    /** 群组名称，用作聊天室名称 */
    private String groupName;

    /** 创建人用户 ID */
    private Long ownerUserId;

    /** 事件发生时间 */
    private Instant occurredAt;

    /** 幂等键：同一次创建的重复投递可据此去重 */
    private String eventId;
}
