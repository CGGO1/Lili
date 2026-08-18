package com.lili.rag.api.mq;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/**
 * 群组删除事件。
 * <p>
 * <b>为什么用事件而不是 Feign：</b>单体时代的 {@code GroupDeleteService} 直接操作了
 * chat / qa / assistant / document / ingestion / metrics 六个模块的 Mapper，
 * 这是拆分中耦合最重的一处。拆成微服务后若改成同步 Feign 串行调用，
 * 会形成「一个删除请求横跨 5 个服务的分布式事务」，任一节点抖动都会留下脏数据。
 * <p>
 * 因此改为 identity-service 在本地事务提交后广播本事件，各服务
 * <b>幂等地</b>清理自己名下的数据，达成最终一致。
 * </p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class GroupDeletedMessage implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 被删除的群组 ID */
    private Long groupId;

    /** 操作人用户 ID，用于审计 */
    private Long operatorUserId;

    /** 事件发生时间 */
    private Instant occurredAt;

    /** 幂等键：同一次删除的重复投递可据此去重 */
    private String eventId;
}
