package com.lili.rag.chat.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.content.Media;
import org.springframework.ai.model.ModelOptionsUtils;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletion;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletion.Choice;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletionMessage;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletionMessage.ChatCompletionFunction;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletionMessage.ToolCall;
import org.springframework.ai.openai.api.OpenAiApi.ChatCompletionRequest;
import org.springframework.ai.openai.api.OpenAiApi.FunctionTool;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StreamUtils;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Zhipu GLM vision chat model with native {@code video_url} / {@code file_url}
 * content-part support.
 *
 * <p>Spring AI's {@code OpenAiApi.MediaContent} only understands
 * {@code image_url} / {@code input_audio} / {@code input_file}, while
 * GLM-4.6V-Flash expects {@code video_url.url} and {@code file_url.url}.
 * Because {@link ChatCompletionMessage#rawContent()} is an {@link Object}
 * serialized as-is by Jackson, this model rebuilds user message content as a
 * list of plain maps so the Zhipu-compatible JSON is emitted verbatim.</p>
 *
 * <p>Tool calling (ReactAgent) and streaming are supported, mirroring the
 * request/response conversion of {@code OpenAiChatModel}.</p>
 */
public class GlmMediaChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(GlmMediaChatModel.class);

    private final OpenAiApi openAiApi;
    private final OpenAiChatOptions defaultOptions;
    private final ToolCallingManager toolCallingManager;

    public GlmMediaChatModel(OpenAiApi openAiApi, OpenAiChatOptions defaultOptions,
                             ToolCallingManager toolCallingManager) {
        this.openAiApi = openAiApi;
        this.defaultOptions = defaultOptions;
        this.toolCallingManager = toolCallingManager;
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        OpenAiChatOptions requestOptions = buildRequestOptions(prompt);
        ChatCompletionRequest request = createRequest(prompt, requestOptions, false);
        ResponseEntity<ChatCompletion> completionEntity = openAiApi.chatCompletionEntity(request);
        ChatCompletion completion = completionEntity.getBody();
        if (completion == null || completion.choices() == null) {
            log.warn("No chat completion returned for prompt: {}", prompt);
            return new ChatResponse(List.of());
        }
        return toChatResponse(completion, request);
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        OpenAiChatOptions requestOptions = buildRequestOptions(prompt);
        ChatCompletionRequest request = createRequest(prompt, requestOptions, true);
        return openAiApi.chatCompletionStream(request)
                .map(this::chunkToCompletion)
                .map(completion -> {
                    try {
                        return toChatResponse(completion, request);
                    } catch (Exception e) {
                        log.error("Error processing chat completion chunk", e);
                        return new ChatResponse(List.of());
                    }
                });
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return OpenAiChatOptions.fromOptions(this.defaultOptions);
    }

    /**
     * Merges runtime prompt options with the model defaults, so model name,
     * temperature and tool callbacks from the agent / ChatClient are honored.
     */
    private OpenAiChatOptions buildRequestOptions(Prompt prompt) {
        OpenAiChatOptions runtimeOptions = null;
        if (prompt.getOptions() != null) {
            if (prompt.getOptions() instanceof ToolCallingChatOptions toolCallingChatOptions) {
                runtimeOptions = ModelOptionsUtils.copyToTarget(toolCallingChatOptions,
                        ToolCallingChatOptions.class, OpenAiChatOptions.class);
            } else {
                runtimeOptions = ModelOptionsUtils.copyToTarget(prompt.getOptions(), ChatOptions.class,
                        OpenAiChatOptions.class);
            }
        }
        OpenAiChatOptions merged = ModelOptionsUtils.merge(runtimeOptions, this.defaultOptions,
                OpenAiChatOptions.class);
        if (!StringUtils.hasText(merged.getModel())) {
            merged.setModel(this.defaultOptions.getModel());
        }
        return merged;
    }

    private ChatCompletionRequest createRequest(Prompt prompt, OpenAiChatOptions requestOptions, boolean stream) {
        List<ChatCompletionMessage> messages = toChatCompletionMessages(prompt.getInstructions());
        ChatCompletionRequest request = new ChatCompletionRequest(messages, stream);
        request = ModelOptionsUtils.merge(requestOptions, request, ChatCompletionRequest.class);

        List<ToolDefinition> toolDefinitions = this.toolCallingManager.resolveToolDefinitions(requestOptions);
        if (!CollectionUtils.isEmpty(toolDefinitions)) {
            request = ModelOptionsUtils.merge(
                    OpenAiChatOptions.builder().tools(toFunctionTools(toolDefinitions)).build(),
                    request,
                    ChatCompletionRequest.class);
        }
        if (request.streamOptions() != null && !stream) {
            request = request.streamOptions(null);
        }
        return request;
    }

    private List<ChatCompletionMessage> toChatCompletionMessages(List<Message> instructions) {
        List<ChatCompletionMessage> result = new ArrayList<>();
        for (Message message : instructions) {
            MessageType type = message.getMessageType();
            if (type == MessageType.USER || type == MessageType.SYSTEM) {
                Object content = message.getText();
                if (message instanceof UserMessage userMessage
                        && !CollectionUtils.isEmpty(userMessage.getMedia())) {
                    content = buildContentParts(userMessage);
                }
                result.add(new ChatCompletionMessage(content,
                        ChatCompletionMessage.Role.valueOf(type.name())));
            } else if (type == MessageType.ASSISTANT) {
                AssistantMessage assistantMessage = (AssistantMessage) message;
                List<ToolCall> toolCalls = null;
                if (!CollectionUtils.isEmpty(assistantMessage.getToolCalls())) {
                    toolCalls = assistantMessage.getToolCalls().stream().map(toolCall -> {
                        ChatCompletionFunction function =
                                new ChatCompletionFunction(toolCall.name(), toolCall.arguments());
                        return new ToolCall(toolCall.id(), toolCall.type(), function);
                    }).toList();
                }
                result.add(new ChatCompletionMessage(assistantMessage.getText(),
                        ChatCompletionMessage.Role.ASSISTANT, null, null, toolCalls,
                        null, null, null, null));
            } else if (type == MessageType.TOOL) {
                ToolResponseMessage toolMessage = (ToolResponseMessage) message;
                toolMessage.getResponses().forEach(response ->
                        org.springframework.util.Assert.isTrue(response.id() != null,
                                "ToolResponseMessage must have an id"));
                for (ToolResponseMessage.ToolResponse response : toolMessage.getResponses()) {
                    result.add(new ChatCompletionMessage(response.responseData(),
                            ChatCompletionMessage.Role.TOOL, response.name(), response.id(),
                            null, null, null, null, null));
                }
            } else {
                throw new IllegalArgumentException("Unsupported message type: " + type);
            }
        }
        return result;
    }

    /**
     * Builds Zhipu-compatible content parts: text / image_url / video_url / file_url.
     * <p>Per Zhipu docs, a single request cannot mix file, video and image inputs;
     * the caller validates that only one media kind is used.</p>
     */
    private List<Map<String, Object>> buildContentParts(UserMessage userMessage) {
        List<Map<String, Object>> parts = new ArrayList<>();
        if (StringUtils.hasText(userMessage.getText())) {
            parts.add(Map.of("type", "text", "text", userMessage.getText()));
        }
        for (Media media : userMessage.getMedia()) {
            parts.add(toMediaPart(media));
        }
        return parts;
    }

    private Map<String, Object> toMediaPart(Media media) {
        String mime = media.getMimeType() != null ? media.getMimeType().toString().toLowerCase() : "";
        String dataUrl = toDataUrl(media);
        if (mime.startsWith("image/")) {
            return Map.of("type", "image_url", "image_url", Map.of("url", dataUrl));
        }
        if (mime.startsWith("video/")) {
            return Map.of("type", "video_url", "video_url", Map.of("url", dataUrl));
        }
        return Map.of("type", "file_url", "file_url", Map.of("url", dataUrl));
    }

    private String toDataUrl(Media media) {
        String mime = media.getMimeType() != null ? media.getMimeType().toString() : "application/octet-stream";
        byte[] bytes;
        Object data = media.getData();
        if (data instanceof byte[] raw) {
            bytes = raw;
        } else if (data instanceof Resource resource) {
            try (InputStream inputStream = resource.getInputStream()) {
                bytes = StreamUtils.copyToByteArray(inputStream);
            } catch (IOException exception) {
                throw new IllegalStateException("Failed to read media bytes", exception);
            }
        } else if (data instanceof String text) {
            return text.startsWith("data:") ? text : text;
        } else {
            throw new IllegalArgumentException(
                    "Unsupported media data type: " + (data == null ? "null" : data.getClass().getSimpleName()));
        }
        return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }

    private ChatResponse toChatResponse(ChatCompletion completion, ChatCompletionRequest request) {
        List<Choice> choices = completion.choices();
        if (choices == null) {
            return new ChatResponse(List.of());
        }
        List<Generation> generations = choices.stream().map(choice -> {
            Map<String, Object> metadata = Map.of(
                    "id", completion.id() != null ? completion.id() : "",
                    "role", choice.message().role() != null ? choice.message().role().name() : "",
                    "index", choice.index() != null ? choice.index() : 0,
                    "finishReason", finishReason(choice.finishReason()),
                    "refusal", StringUtils.hasText(choice.message().refusal())
                            ? choice.message().refusal() : "",
                    "annotations", choice.message().annotations() != null
                            ? choice.message().annotations() : List.of());
            List<AssistantMessage.ToolCall> toolCalls = choice.message().toolCalls() == null ? List.of()
                    : choice.message().toolCalls().stream()
                            .map(toolCall -> new AssistantMessage.ToolCall(toolCall.id(), "function",
                                    toolCall.function().name(), toolCall.function().arguments()))
                            .toList();
            AssistantMessage assistantMessage = AssistantMessage.builder()
                    .content(choice.message().content())
                    .properties(metadata)
                    .toolCalls(toolCalls)
                    .build();
            return new Generation(assistantMessage,
                    ChatGenerationMetadata.builder().finishReason(finishReason(choice.finishReason())).build());
        }).toList();

        OpenAiApi.Usage usage = completion.usage();
        Usage chatUsage = usage != null
                ? new DefaultUsage(usage.promptTokens(), usage.completionTokens(), usage.totalTokens(), usage)
                : new EmptyUsage();
        ChatResponseMetadata responseMetadata = ChatResponseMetadata.builder()
                .id(completion.id() != null ? completion.id() : "")
                .usage(chatUsage)
                .model(completion.model() != null ? completion.model() : "")
                .keyValue("created", completion.created() != null ? completion.created() : 0L)
                .build();
        return new ChatResponse(generations, responseMetadata);
    }

    private OpenAiApi.ChatCompletion chunkToCompletion(OpenAiApi.ChatCompletionChunk chunk) {
        List<Choice> choices = chunk.choices() == null ? List.of()
                : chunk.choices().stream()
                .map(chunkChoice -> new Choice(chunkChoice.finishReason(), chunkChoice.index(),
                        chunkChoice.delta(), chunkChoice.logprobs()))
                .toList();
        return new OpenAiApi.ChatCompletion(chunk.id(), choices, chunk.created(), chunk.model(),
                chunk.serviceTier(), chunk.systemFingerprint(), "chat.completion", chunk.usage());
    }

    private String finishReason(OpenAiApi.ChatCompletionFinishReason finishReason) {
        return finishReason == null ? "" : finishReason.name();
    }

    private List<FunctionTool> toFunctionTools(List<ToolDefinition> toolDefinitions) {
        return toolDefinitions.stream().map(toolDefinition -> {
            FunctionTool.Function function = new FunctionTool.Function(
                    toolDefinition.description(), toolDefinition.name(), toolDefinition.inputSchema());
            return new FunctionTool(function);
        }).toList();
    }
}
