package com.lili.rag.api.mq;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.FanoutExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 全服务共享的 RabbitMQ 基础设施配置。
 * <p>
 * 单体拆分后，同一套交换机被多个服务同时作为生产者/消费者使用。
 * 把「JSON 序列化器 + RabbitTemplate + 交换机声明」收敛到这里，
 * 各服务只需在自己的配置类里声明<b>它自己消费的队列与绑定</b>，
 * 避免每个服务复制一份拓扑常量导致对不上。
 * </p>
 * <h3>交换机清单</h3>
 * <ul>
 *   <li>{@code lili.document.ingestion.exchange}（topic）：knowledge 发布摄入任务，ingestion 消费；</li>
 *   <li>{@code lili.group.created.exchange}（fanout）：identity 广播建群，qa 补建聊天室；</li>
 *   <li>{@code lili.group.deleted.exchange}（fanout）：identity 广播群组删除，四个下游各自清理；</li>
 *   <li>{@code lili.llm.usage.exchange}（topic）：qa/assistant 异步上报用量，metrics 落库。</li>
 * </ul>
 * <p>
 * 交换机声明是幂等的，重复启动不会报错；未连接 RabbitMQ 的服务（如 gateway）
 * 因不存在 {@link ConnectionFactory} 而整体不生效。
 * </p>
 */
@Configuration
@ConditionalOnClass(RabbitTemplate.class)
public class LiliMqConfiguration {

    /**
     * JSON 消息转换器：让全链路以 JSON 收发消息体。
     * <p>Spring Boot 自动配置会把该 Bean 同时应用到 RabbitTemplate 与监听器容器。</p>
     */
    @Bean
    @ConditionalOnMissingBean(MessageConverter.class)
    public MessageConverter liliRabbitMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    /**
     * 统一的发送模板。
     * <p>Bean 名保持为 {@code ingestionRabbitTemplate}，兼容既有注入点的 {@code @Qualifier}。</p>
     */
    @Bean("ingestionRabbitTemplate")
    @ConditionalOnMissingBean(name = "ingestionRabbitTemplate")
    public RabbitTemplate ingestionRabbitTemplate(ConnectionFactory connectionFactory, MessageConverter converter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(converter);
        return template;
    }

    /** 监听器容器工厂，供各服务的 {@code @RabbitListener} 复用 */
    @Bean("ingestionListenerContainerFactory")
    @ConditionalOnMissingBean(name = "ingestionListenerContainerFactory")
    public SimpleRabbitListenerContainerFactory ingestionListenerContainerFactory(
            ConnectionFactory connectionFactory, MessageConverter converter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setMessageConverter(converter);
        return factory;
    }

    /** 文档摄入主交换机 */
    @Bean
    public TopicExchange liliIngestionExchange() {
        return ExchangeBuilder.topicExchange(LiliMqTopology.INGESTION_EXCHANGE).durable(true).build();
    }

    /** 文档摄入死信交换机 */
    @Bean
    public TopicExchange liliIngestionDlx() {
        return ExchangeBuilder.topicExchange(LiliMqTopology.INGESTION_DLX).durable(true).build();
    }

    /** 群组创建广播交换机（fanout：qa 据此补建聊天室） */
    @Bean
    public FanoutExchange liliGroupCreatedExchange() {
        return ExchangeBuilder.fanoutExchange(LiliMqTopology.GROUP_CREATED_EXCHANGE).durable(true).build();
    }

    /** 群组删除广播交换机（fanout：下游各建各的队列，互不影响） */
    @Bean
    public FanoutExchange liliGroupDeletedExchange() {
        return ExchangeBuilder.fanoutExchange(LiliMqTopology.GROUP_DELETED_EXCHANGE).durable(true).build();
    }

    /** LLM 用量上报交换机 */
    @Bean
    public TopicExchange liliLlmUsageExchange() {
        return ExchangeBuilder.topicExchange(LiliMqTopology.LLM_USAGE_EXCHANGE).durable(true).build();
    }

    /** 文档就绪交换机（ingestion 发布，graph 消费以自动生成图谱） */
    @Bean
    public TopicExchange liliDocumentReadyExchange() {
        return ExchangeBuilder.topicExchange(LiliMqTopology.DOCUMENT_READY_EXCHANGE).durable(true).build();
    }
}
