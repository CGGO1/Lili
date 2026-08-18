package com.lili.rag.engine.storage;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.auth.CurrentUserService.CurrentUser;
import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.common.log.OperationLog;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLConnection;
import java.util.Map;
import java.util.UUID;

/**
 * 文件代理控制器，允许已登录用户通过后端接口读取对象存储中的文件。
 * <p>
 * 主要用于头像、知识库附件等需要受控访问的资源。
 */
@RestController
@RequestMapping("/api/files")
@OperationLog
public class FileController {

    /** 聊天图片专用存储桶 */
    private static final String CHAT_IMAGE_BUCKET = "lili-chat-images";

    /** 单张聊天图片大小上限（10MB） */
    private static final long CHAT_IMAGE_MAX_SIZE = 10L * 1024 * 1024;

    /** max size for a chat media file (image/video/file): 20MB */
    private static final long CHAT_MEDIA_MAX_SIZE = 20L * 1024 * 1024;

    private final ObjectStorageService objectStorageService;
    private final CurrentUserService currentUserService;

    public FileController(ObjectStorageService objectStorageService, CurrentUserService currentUserService) {
        this.objectStorageService = objectStorageService;
        this.currentUserService = currentUserService;
    }

    /**
     * 读取对象存储中的文件并原样返回。
     *
     * @param bucket    存储桶名称
     * @param request   HTTP 请求，用于提取完整的对象键
     * @param response  HTTP 响应
     */
    @GetMapping("/{bucket}/**")
    public void downloadFile(
            @PathVariable String bucket,
            HttpServletRequest request,
            HttpServletResponse response
    ) {
        // 存储桶白名单：仅允许访问受控的默认桶与聊天图片桶，拒绝任意 bucket 探测/越权读取。
        if (!isAllowedBucket(bucket)) {
            response.setStatus(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String objectKey = extractObjectKey(request, bucket);
        if (objectKey == null || objectKey.isBlank()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        // 路径穿越防护：URL 解码后拒绝含 ".."、绝对路径或反斜杠的对象键，避免逃逸出桶目录。
        if (isTraversalKey(objectKey)) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        // 防 MIME 嗅探：禁止浏览器把代理响应当作可执行类型解析
        response.setHeader("X-Content-Type-Options", "nosniff");

        // 头像、聊天图片允许匿名访问：URL 包含不可猜测的 UUID，安全可控；
        // 其他文件（知识库附件等）仍要求登录。
        if (!objectKey.startsWith("avatars/") && !objectKey.startsWith("chat-images/")) {
            currentUserService.getRequiredCurrentUser();
        }

        String contentType = URLConnection.guessContentTypeFromName(objectKey);
        // SVG 含脚本能力，内联渲染存在存储型 XSS 风险：一律以附件方式下载
        boolean isSvg = objectKey.toLowerCase(java.util.Locale.ROOT).endsWith(".svg")
                || "image/svg+xml".equalsIgnoreCase(contentType);
        if (isSvg) {
            response.setHeader("Content-Disposition", "attachment; filename=\"file.svg\"");
            response.setContentType("application/octet-stream");
        } else if (contentType != null) {
            response.setContentType(contentType);
        }

        try (InputStream inputStream = objectStorageService.getObject(bucket, objectKey);
             OutputStream outputStream = response.getOutputStream()) {
            inputStream.transferTo(outputStream);
        } catch (IOException e) {
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
        }
    }

    private String extractObjectKey(HttpServletRequest request, String bucket) {
        String uri = request.getRequestURI();
        String prefix = "/api/files/" + bucket + "/";
        int prefixIndex = uri.indexOf(prefix);
        if (prefixIndex < 0) {
            return null;
        }
        return uri.substring(prefixIndex + prefix.length());
    }

    /** 存储桶白名单：仅默认业务桶（头像/知识库附件）与聊天图片桶可通过本接口读取。 */
    private boolean isAllowedBucket(String bucket) {
        return CHAT_IMAGE_BUCKET.equals(bucket) || objectStorageService.getDefaultBucket().equals(bucket);
    }

    /** 判断对象键是否存在路径穿越风险（含 URL 编码形式的 ".."）。 */
    private boolean isTraversalKey(String objectKey) {
        String decoded = java.net.URLDecoder.decode(objectKey, java.nio.charset.StandardCharsets.UTF_8);
        return objectKey.contains("..")
                || decoded.contains("..")
                || decoded.startsWith("/")
                || decoded.contains("\\");
    }

    /**
     * 上传聊天图片到对象存储，返回可用于消息提交的代理 URL。
     * <p>仅允许已登录用户上传，文件必须为图片，单张上限 {@value #CHAT_IMAGE_MAX_SIZE} 字节（10MB）。</p>
     *
     * @param file 图片文件（表单字段名 {@code file}）
     * @return 包含可访问 URL 的 Map，形如 {@code {"url":"/api/files/lili-chat-images/..."}}
     */
    @PostMapping("/chat-image")
    public ApiResponse<Map<String, String>> uploadChatImage(@RequestParam("file") MultipartFile file) {
        CurrentUser user = currentUserService.getRequiredCurrentUser();
        if (file == null || file.isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }
        String contentType = file.getContentType();
        if (contentType == null || !contentType.startsWith("image/")) {
            throw new BusinessException("仅支持上传图片文件");
        }
        if (file.getSize() > CHAT_IMAGE_MAX_SIZE) {
            throw new BusinessException("图片大小不能超过 10MB");
        }
        String ext = resolveImageExtension(file.getOriginalFilename(), contentType);
        String objectKey = "chat-images/" + user.userId() + "/" + UUID.randomUUID() + ext;
        try (InputStream inputStream = file.getInputStream()) {
            objectStorageService.putObject(CHAT_IMAGE_BUCKET, objectKey, inputStream, file.getSize(), contentType);
        } catch (IOException exception) {
            throw new BusinessException("读取上传文件失败", exception);
        }
        String url = "/api/files/" + CHAT_IMAGE_BUCKET + "/" + objectKey;
        return ApiResponse.success(Map.of("url", url));
    }

    private String resolveImageExtension(String originalFilename, String contentType) {
        if (originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot > 0 && dot < originalFilename.length() - 1) {
                String suffix = originalFilename.substring(dot).toLowerCase();
                if (suffix.matches("\\.(png|jpe?g|gif|webp)")) {
                    return suffix;
                }
            }
        }
        return switch (contentType) {
            case "image/png" -> ".png";
            case "image/jpeg" -> ".jpg";
            case "image/gif" -> ".gif";
            case "image/webp" -> ".webp";
            default -> ".png";
        };
    }

    /**
     * Uploads a chat media file (image / video / file) and returns a proxy URL
     * together with the detected media kind.
     *
     * @param file media file (form field {@code file})
     * @return {@code {"url":"/api/files/lili-chat-images/...","kind":"image|video|file"}}
     */
    @PostMapping("/chat-media")
    public ApiResponse<Map<String, String>> uploadChatMedia(@RequestParam("file") MultipartFile file) {
        CurrentUser user = currentUserService.getRequiredCurrentUser();
        if (file == null || file.isEmpty()) {
            throw new BusinessException("上传文件不能为空");
        }
        if (file.getSize() > CHAT_MEDIA_MAX_SIZE) {
            throw new BusinessException("媒体文件大小不能超过 20MB");
        }
        String contentType = file.getContentType();
        String kind = resolveMediaKind(contentType);
        String ext = resolveMediaExtension(file.getOriginalFilename(), contentType);
        String objectKey = "chat-images/" + user.userId() + "/" + UUID.randomUUID() + ext;
        try (InputStream inputStream = file.getInputStream()) {
            objectStorageService.putObject(CHAT_IMAGE_BUCKET, objectKey, inputStream, file.getSize(),
                    contentType == null ? "application/octet-stream" : contentType);
        } catch (IOException exception) {
            throw new BusinessException("读取上传文件失败", exception);
        }
        String url = "/api/files/" + CHAT_IMAGE_BUCKET + "/" + objectKey;
        return ApiResponse.success(Map.of("url", url, "kind", kind));
    }

    private String resolveMediaKind(String contentType) {
        if (contentType == null) {
            return "file";
        }
        String type = contentType.toLowerCase(java.util.Locale.ROOT);
        // SVG 可内嵌脚本，不按图片处理（见 downloadFile 的附件兜底）
        if ("image/svg+xml".equals(type)) {
            return "file";
        }
        if (type.startsWith("image/")) {
            return "image";
        }
        if (type.startsWith("video/")) {
            return "video";
        }
        return "file";
    }

    private String resolveMediaExtension(String originalFilename, String contentType) {
        if (originalFilename != null) {
            int dot = originalFilename.lastIndexOf('.');
            if (dot > 0 && dot < originalFilename.length() - 1) {
                String suffix = originalFilename.substring(dot).toLowerCase(java.util.Locale.ROOT);
                if (suffix.matches("\\.(png|jpe?g|gif|webp|mp4|webm|mov|m4v|avi|mkv|pdf|txt|md|csv|json|xlsx?|docx?|pptx?|zip|rar|7z)")) {
                    return suffix;
                }
            }
        }
        String kind = resolveMediaKind(contentType);
        return switch (kind) {
            case "image" -> ".png";
            case "video" -> ".mp4";
            default -> ".bin";
        };
    }
}
