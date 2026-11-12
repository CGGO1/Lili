package com.lili.rag.assistant.support;

import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.engine.storage.ObjectStorageService;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.content.Media;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Converts user-uploaded media (image / video / file) into Spring AI
 * {@link Media} objects and builds multimodal {@link UserMessage}s.
 *
 * <p>Multimodal endpoints need directly accessible media bytes, while the
 * frontend only holds internal proxy URLs (e.g. {@code /api/files/...}).
 * This service reads the bytes from local file storage and hands them to the model as
 * base64 data URLs, avoiding public-network reachability issues.</p>
 */
@Service
public class ChatMediaService {

    private static final String PROXY_PREFIX = "/api/files/";

    /** Chat media dedicated bucket, aligned with {@code FileController#CHAT_IMAGE_BUCKET}. */
    private static final String CHAT_IMAGE_BUCKET = "lili-chat-images";

    /** Maximum media items in one request. */
    public static final int MAX_MEDIA_COUNT = 8;

    private final ObjectStorageService objectStorageService;

    public ChatMediaService(ObjectStorageService objectStorageService) {
        this.objectStorageService = objectStorageService;
    }

    /**
     * Validates that a request carries at most one media kind.
     * <p>Zhipu GLM-4.6V-Flash cannot understand files, videos and images in the
     * same request, so mixing kinds is rejected up front.</p>
     *
     * @param media media list, may be {@code null}
     * @return the normalized media list
     */
    public List<ChatMedia> validateSingleKind(List<ChatMedia> media) {
        List<ChatMedia> normalized = normalize(media);
        if (normalized.size() <= 1) {
            return normalized;
        }
        String firstKind = normalized.get(0).kind();
        for (ChatMedia item : normalized) {
            if (!firstKind.equals(item.kind())) {
                throw new BusinessException(
                        "一次只能发送图片、视频或文件中的一种，不能混合上传");
            }
        }
        return normalized;
    }

    /**
     * Builds a user message from text and media (image/video/file).
     */
    public UserMessage buildUserMessage(String text, List<ChatMedia> media) {
        List<Media> resolved = toMedia(media);
        if (resolved.isEmpty()) {
            return new UserMessage(text == null ? "" : text);
        }
        String content = (text == null || text.isBlank()) ? "请结合上传的媒体内容回答。" : text;
        return UserMessage.builder().text(content).media(resolved).build();
    }

    /**
     * Converts media items to Spring AI {@link Media} objects with the correct
     * mime type, reading bytes from data URLs or /api/files proxy URLs.
     */
    public List<Media> toMedia(List<ChatMedia> media) {
        List<ChatMedia> normalized = normalize(media);
        if (normalized.isEmpty()) {
            return List.of();
        }
        List<Media> result = new ArrayList<>(normalized.size());
        for (ChatMedia item : normalized) {
            ResolvedMedia resolved = resolve(item);
            result.add(new Media(resolved.mediaType(), new ByteArrayResource(resolved.bytes(), "chat-media")));
        }
        return result;
    }

    private List<ChatMedia> normalize(List<ChatMedia> media) {
        if (media == null || media.isEmpty()) {
            return List.of();
        }
        if (media.size() > MAX_MEDIA_COUNT) {
            throw new BusinessException("最多上传 " + MAX_MEDIA_COUNT + " 个媒体文件");
        }
        List<ChatMedia> result = new ArrayList<>(media.size());
        for (ChatMedia item : media) {
            if (item == null || item.url() == null || item.url().isBlank()) {
                continue;
            }
            result.add(item);
        }
        return result;
    }

    private ResolvedMedia resolve(ChatMedia media) {
        byte[] bytes;
        MediaType mediaType;
        String url = media.url();
        if (url.startsWith("data:")) {
            int comma = url.indexOf(',');
            if (comma < 0) {
                throw new BusinessException("非法的媒体数据（缺少逗号分隔符）");
            }
            String meta = url.substring(5, comma);
            String base64 = url.substring(comma + 1);
            try {
                bytes = Base64.getDecoder().decode(base64);
            } catch (IllegalArgumentException exception) {
                throw new BusinessException("非法的 base64 媒体数据");
            }
            mediaType = resolveMediaTypeByMeta(meta, media.kind());
        } else if (url.startsWith(PROXY_PREFIX)) {
            String rest = url.substring(PROXY_PREFIX.length());
            int slash = rest.indexOf('/');
            if (slash < 0) {
                throw new BusinessException("非法的媒体地址（缺少对象键）");
            }
            String bucket = rest.substring(0, slash);
            String objectKey = rest.substring(slash + 1);
            if (!isAllowedBucket(bucket)) {
                throw new BusinessException("不允许访问的存储桶");
            }
            if (objectKey.isBlank() || objectKey.contains("..")) {
                throw new BusinessException("非法的对象键");
            }
            try (InputStream inputStream = objectStorageService.getObject(bucket, objectKey)) {
                bytes = StreamUtils.copyToByteArray(inputStream);
            } catch (IOException exception) {
                throw new BusinessException("读取媒体文件失败: " + exception.getMessage());
            }
            mediaType = resolveMediaTypeByKey(objectKey, media.kind());
        } else {
            throw new BusinessException("不支持的媒体地址: " + url);
        }
        return new ResolvedMedia(bytes, mediaType);
    }

    /** Whitelist check: default business bucket or the chat-media bucket. */
    private boolean isAllowedBucket(String bucket) {
        return CHAT_IMAGE_BUCKET.equals(bucket) || objectStorageService.getDefaultBucket().equals(bucket);
    }

    private MediaType resolveMediaTypeByMeta(String meta, String kind) {
        String mime = meta.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (mime.startsWith("image/")) {
            return imageType(mime);
        }
        if (mime.startsWith("video/")) {
            return MediaType.parseMediaType(mime);
        }
        if (mime.startsWith("audio/")) {
            return MediaType.parseMediaType(mime);
        }
        if (mime.equals("application/octet-stream") || mime.isBlank()) {
            return fallbackType(kind);
        }
        return MediaType.parseMediaType(mime);
    }

    private MediaType resolveMediaTypeByKey(String objectKey, String kind) {
        String lower = objectKey.toLowerCase(Locale.ROOT);
        if (kind.equals("video")) {
            if (lower.endsWith(".webm")) return MediaType.parseMediaType("video/webm");
            if (lower.endsWith(".mov")) return MediaType.parseMediaType("video/quicktime");
            if (lower.endsWith(".m4v")) return MediaType.parseMediaType("video/x-m4v");
            if (lower.endsWith(".avi")) return MediaType.parseMediaType("video/x-msvideo");
            if (lower.endsWith(".mkv")) return MediaType.parseMediaType("video/x-matroska");
            return MediaType.parseMediaType("video/mp4");
        }
        if (kind.equals("file")) {
            if (lower.endsWith(".pdf")) return MediaType.APPLICATION_PDF;
            if (lower.endsWith(".txt")) return MediaType.parseMediaType("text/plain");
            if (lower.endsWith(".md")) return MediaType.parseMediaType("text/markdown");
            if (lower.endsWith(".csv")) return MediaType.parseMediaType("text/csv");
            if (lower.endsWith(".json")) return MediaType.APPLICATION_JSON;
            if (lower.endsWith(".xlsx")) return MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            if (lower.endsWith(".xls")) return MediaType.parseMediaType("application/vnd.ms-excel");
            if (lower.endsWith(".docx")) return MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
            if (lower.endsWith(".doc")) return MediaType.parseMediaType("application/msword");
            if (lower.endsWith(".pptx")) return MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.presentationml.presentation");
            if (lower.endsWith(".ppt")) return MediaType.parseMediaType("application/vnd.ms-powerpoint");
            return MediaType.parseMediaType("application/octet-stream");
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return MediaType.IMAGE_JPEG;
        if (lower.endsWith(".gif")) return MediaType.IMAGE_GIF;
        if (lower.endsWith(".webp")) return MediaType.parseMediaType("image/webp");
        if (lower.endsWith(".svg")) return MediaType.parseMediaType("image/svg+xml");
        return MediaType.IMAGE_PNG;
    }

    private MediaType imageType(String mime) {
        return switch (mime) {
            case "image/jpeg" -> MediaType.IMAGE_JPEG;
            case "image/gif" -> MediaType.IMAGE_GIF;
            case "image/webp" -> MediaType.parseMediaType("image/webp");
            case "image/svg+xml" -> MediaType.parseMediaType("image/svg+xml");
            default -> MediaType.IMAGE_PNG;
        };
    }

    private MediaType fallbackType(String kind) {
        return switch (kind) {
            case "video" -> MediaType.parseMediaType("video/mp4");
            case "file" -> MediaType.parseMediaType("application/octet-stream");
            default -> MediaType.IMAGE_PNG;
        };
    }

    private record ResolvedMedia(byte[] bytes, MediaType mediaType) {
    }
}
