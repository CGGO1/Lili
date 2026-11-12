package com.lili.rag.chat.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.web.client.HttpStatusCodeException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.List;

/**
 * 限流自动重试 {@link ChatModel} 包装器。
 * <p>
 * 当模型返回 429 Too Many Requests（或其它限流错误）时，在重试窗口（默认 3 分钟）内
 * 不限次数退避重试，直到成功或超时，无需调用方感知。
 * 同步 {@link #call(Prompt)} 与流式 {@link #stream(Prompt)} 均支持限流重试；
 * 若配置了多个候选模型（保留扩展能力），每次 429 后轮换尝试。
 * </p>
 */
public class RateLimitFallbackChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFallbackChatModel.class);

    private final List<ChatModel> candidates;
    /** 限流重试总时长（毫秒），默认 1 分钟 */
    private final long retryTimeoutMs;
    /** 两次限流重试之间的间隔（毫秒） */
    private final long retryBackoffMs;

    public RateLimitFallbackChatModel(List<ChatModel> candidates, long retryTimeoutMs, long retryBackoffMs) {
        this.candidates = List.copyOf(candidates);
        this.retryTimeoutMs = retryTimeoutMs > 0 ? retryTimeoutMs : 60_000L;
        this.retryBackoffMs = retryBackoffMs > 0 ? retryBackoffMs : 2_000L;
    }

    /**
     * 同步调用：在 {@code retryTimeoutMs}（默认 1 分钟）内不限次数重试，
     * 每次 429 后短暂退避并轮换到下一个候选模型，直到某个模型成功或超时。
     */
    @Override
    public ChatResponse call(Prompt prompt) {
        long deadline = System.currentTimeMillis() + retryTimeoutMs;
        int index = 0;
        Throwable lastRateLimitError = null;
        while (System.currentTimeMillis() < deadline) {
            ChatModel candidate = candidates.get(index % candidates.size());
            try {
                return candidate.call(prompt);
            } catch (RuntimeException exception) {
                if (!isRateLimitError(exception)) {
                    throw exception;
                }
                lastRateLimitError = exception;
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    break;
                }
                long backoff = Math.min(retryBackoffMs, remaining);
                log.warn("模型 {} 触发限流(429)，{}ms 后重试，剩余 {}ms，候选模型 {}",
                        modelName(candidate), backoff, remaining,
                        candidates.stream().map(RateLimitFallbackChatModel::modelName).toList());
                sleep(backoff);
                index++;
            }
        }
        throw new RateLimitExhaustedException(
                "模型在 " + (retryTimeoutMs / 1000) + " 秒内持续限流(429)，请稍后重试", lastRateLimitError);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> streamWithCandidates(0, System.currentTimeMillis() + retryTimeoutMs, prompt));
    }

    /**
     * 依次尝试候选模型：限流错误时退避后重新订阅（轮换候选），
     * 在 1 分钟截止时间内不限次数重试；429 通常发生在请求阶段（尚未产出内容），
     * 因此从头重试不会产生重复片段。
     */
    private Flux<ChatResponse> streamWithCandidates(int index, long deadline, Prompt prompt) {
        if (System.currentTimeMillis() >= deadline) {
            return Flux.error(new RateLimitExhaustedException(
                    "模型在 " + (retryTimeoutMs / 1000) + " 秒内持续限流(429)，请稍后重试"));
        }
        ChatModel candidate = candidates.get(index % candidates.size());
        return Flux.defer(() -> candidate.stream(prompt)).onErrorResume(error -> {
            if (isRateLimitError(error)) {
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    return Flux.error(new RateLimitExhaustedException(
                            "模型在 " + (retryTimeoutMs / 1000) + " 秒内持续限流(429)，请稍后重试", error));
                }
                long backoff = Math.min(retryBackoffMs, remaining);
                log.warn("模型 {} 流式调用触发限流(429)，{}ms 后重试，剩余 {}ms，候选模型 {}",
                        modelName(candidate), backoff, remaining,
                        candidates.stream().map(RateLimitFallbackChatModel::modelName).toList());
                return Mono.delay(Duration.ofMillis(backoff))
                        .flatMapMany(ignored -> streamWithCandidates(index + 1, deadline, prompt));
            }
            return Flux.error(error);
        });
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return candidates.get(0).getDefaultOptions();
    }

    /**
     * 判断是否为 429 / 限流类错误：兼容 Spring AI 的 NonTransientAiException /
     * TransientAiException 以及 RestClient/WebClient 抛出的 HttpStatusCodeException。
     */
    private static boolean isRateLimitError(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof HttpStatusCodeException exception
                    && exception.getStatusCode().value() == 429) {
                return true;
            }
            if (current instanceof NonTransientAiException exception
                    && isRateLimitMessage(exception.getMessage())) {
                return true;
            }
            if (current instanceof TransientAiException exception
                    && isRateLimitMessage(exception.getMessage())) {
                return true;
            }
            current = current.getCause();
        }
        return isRateLimitMessage(throwable.getMessage());
    }

    private static boolean isRateLimitMessage(String message) {
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase();
        // 智谱免费档限流返回 HTTP 429 + 中文提示（错误码 1305），一并识别
        return lower.contains("429") || lower.contains("too many requests")
                || lower.contains("rate limit") || lower.contains("访问量过大")
                || lower.contains("请稍后再试") || lower.contains("1305");
    }

    private static String modelName(ChatModel model) {
        ChatOptions options = model.getDefaultOptions();
        if (options == null || options.getModel() == null) {
            return model.getClass().getSimpleName();
        }
        return options.getModel();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("限流重试被中断", interrupted);
        }
    }

    /**
     * 全部候选模型均限流时抛出，业务侧可按普通模型错误处理。
     */
    public static class RateLimitExhaustedException extends RuntimeException {
        public RateLimitExhaustedException(String message, Throwable cause) {
            super(message, cause);
        }

        public RateLimitExhaustedException(String message) {
            super(message);
        }
    }
}
