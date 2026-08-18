package com.lili.rag.api.mq;

/**
 * 全局 MQ 拓扑常量。
 * <p>
 * 交换机 / 队列 / 路由键的字面量集中在这里，避免生产者与消费者各写一份字符串导致对不上。
 * </p>
 */
public final class LiliMqTopology {

    private LiliMqTopology() {
    }

    // ============ 文档摄入（knowledge -> ingestion） ============
    // 注：交换机 / 队列 / 路由键沿用单体时代的字面量，升级到微服务后无需重建 RabbitMQ 拓扑。
    public static final String INGESTION_EXCHANGE = "lili.document.ingestion.exchange";
    public static final String INGESTION_QUEUE = "lili.document.ingestion.queue";
    public static final String INGESTION_ROUTING_KEY = "document.ingestion";
    public static final String INGESTION_DLX = "lili.document.ingestion.dlx";
    public static final String INGESTION_DLQ = "lili.document.ingestion.dlq";
    /** 死信路由键与主路由键一致，便于从 DLQ 回放到主队列 */
    public static final String INGESTION_DL_ROUTING_KEY = INGESTION_ROUTING_KEY;

    // ============ 群组创建广播（identity -> qa） ============
    /** fanout 交换机：目前只有 qa 订阅（补建聊天室），保留 fanout 以便后续服务无侵入接入 */
    public static final String GROUP_CREATED_EXCHANGE = "lili.group.created.exchange";
    public static final String GROUP_CREATED_QUEUE_QA = "lili.group.created.qa.queue";

    // ============ 群组删除广播（identity -> knowledge / ingestion / qa / metrics） ============
    /** fanout 交换机：群组删除是广播事件，每个下游各自清理自己归属的数据 */
    public static final String GROUP_DELETED_EXCHANGE = "lili.group.deleted.exchange";
    public static final String GROUP_DELETED_QUEUE_KNOWLEDGE = "lili.group.deleted.knowledge.queue";
    public static final String GROUP_DELETED_QUEUE_INGESTION = "lili.group.deleted.ingestion.queue";
    public static final String GROUP_DELETED_QUEUE_QA = "lili.group.deleted.qa.queue";
    public static final String GROUP_DELETED_QUEUE_METRICS = "lili.group.deleted.metrics.queue";

    // ============ LLM 用量上报（qa / assistant -> metrics） ============
    public static final String LLM_USAGE_EXCHANGE = "lili.llm.usage.exchange";
    public static final String LLM_USAGE_QUEUE = "lili.llm.usage.queue";
    public static final String LLM_USAGE_ROUTING_KEY = "llm.usage";

    // ============ 文档就绪（ingestion -> graph，自动生成图谱） ============
    public static final String DOCUMENT_READY_EXCHANGE = "lili.document.ready.exchange";
    public static final String DOCUMENT_READY_QUEUE_GRAPH = "lili.document.ready.graph.queue";
    public static final String DOCUMENT_READY_ROUTING_KEY = "document.ready";
}
