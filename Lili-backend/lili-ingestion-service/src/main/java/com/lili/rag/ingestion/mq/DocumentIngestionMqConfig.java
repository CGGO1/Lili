package com.lili.rag.ingestion.mq;

import com.lili.rag.api.mq.LiliMqTopology;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 文档摄入 RabbitMQ 配置（ingestion-service 消费者侧）。
 * <p>
 * 交换机、JSON 转换器、发送模板与监听器工厂由 {@code com.lili.rag.api.mq.LiliMqConfiguration}
 * 统一声明，这里只负责 ingestion 自己消费的<b>队列与绑定</b>（主队列 + 死信队列）。
 * 这样生产者（knowledge-service）与消费者（ingestion-service）不会各自重复声明同一交换机。
 * </p>
 */
@Configuration
public class DocumentIngestionMqConfig {

    /** 主队列 */
    public static final String QUEUE = "lili.document.ingestion.queue";
    /** 死信队列 */
    public static final String DLQ = "lili.document.ingestion.dlq";

    @Bean
    public Queue ingestionQueue() {
        return QueueBuilder.durable(QUEUE)
                .deadLetterExchange(LiliMqTopology.INGESTION_DLX)
                .deadLetterRoutingKey(LiliMqTopology.INGESTION_DL_ROUTING_KEY)
                .build();
    }

    @Bean
    public TopicExchange ingestionExchange() {
        return org.springframework.amqp.core.ExchangeBuilder
                .topicExchange(LiliMqTopology.INGESTION_EXCHANGE).durable(true).build();
    }

    @Bean
    public Binding ingestionBinding() {
        return BindingBuilder
                .bind(ingestionQueue())
                .to(ingestionExchange())
                .with(LiliMqTopology.INGESTION_ROUTING_KEY);
    }

    @Bean
    public Queue ingestionDlq() {
        return QueueBuilder.durable(DLQ).build();
    }

    @Bean
    public TopicExchange ingestionDlx() {
        return org.springframework.amqp.core.ExchangeBuilder
                .topicExchange(LiliMqTopology.INGESTION_DLX).durable(true).build();
    }

    @Bean
    public Binding ingestionDlqBinding() {
        return BindingBuilder
                .bind(ingestionDlq())
                .to(ingestionDlx())
                .with(LiliMqTopology.INGESTION_DL_ROUTING_KEY);
    }
}
