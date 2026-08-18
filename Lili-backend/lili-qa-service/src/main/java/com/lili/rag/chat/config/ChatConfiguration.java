package com.lili.rag.chat.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * 对话模型模块配置。
 * <p>
 * 负责把 {@link ChatModelProperties} 注册为 Spring Bean，
 * 使 {@code lili.chat.*} 配置项可被注入使用。
 * </p>
 */
@Configuration
@EnableConfigurationProperties(ChatModelProperties.class)
public class ChatConfiguration {
}
