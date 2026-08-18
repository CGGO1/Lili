package com.lili.rag.ocr.adapter;

import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.engine.storage.ObjectStorageService;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/** 图片解析：支持 data URL 与 /api/files/ 代理 URL。 */
@Component
public class OcrImageSupport {

    private static final String PROXY_PREFIX = "/api/files/";

    private final ObjectStorageService objectStorageService;

    public OcrImageSupport(ObjectStorageService objectStorageService) {
        this.objectStorageService = objectStorageService;
    }

    /** 解析后的图片：mime + base64 内容。 */
    public record ResolvedImage(String mime, String base64) {
        public String toDataUrl() {
            return "data:" + mime + ";base64," + base64;
        }
    }

    public List<ResolvedImage> resolve(List<String> imageUrls) {
        if (imageUrls == null || imageUrls.isEmpty()) {
            throw new BusinessException("至少需要一张图片");
        }
        if (imageUrls.size() > 8) {
            throw new BusinessException("单次最多识别 8 张图片");
        }
        List<ResolvedImage> result = new ArrayList<>(imageUrls.size());
        for (String url : imageUrls) {
            if (url == null || url.isBlank()) {
                continue;
            }
            result.add(resolveOne(url.trim()));
        }
        if (result.isEmpty()) {
            throw new BusinessException("图片地址均为空");
        }
        return result;
    }

    private ResolvedImage resolveOne(String url) {
        if (url.startsWith("data:")) {
            return resolveDataUrl(url);
        }
        if (url.startsWith(PROXY_PREFIX)) {
            return resolveProxyUrl(url);
        }
        // 纯 base64 兼容
        try {
            byte[] bytes = Base64.getDecoder().decode(url);
            return new ResolvedImage("image/jpeg", Base64.getEncoder().encodeToString(bytes));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("不支持的图片地址（仅支持 data URL 或 /api/files/ 代理地址）");
        }
    }

    private ResolvedImage resolveDataUrl(String url) {
        int comma = url.indexOf(',');
        if (comma < 0) {
            throw new BusinessException("非法的 data URL（缺少逗号分隔符）");
        }
        String meta = url.substring(5, comma);
        String base64 = url.substring(comma + 1);
        String mime = "image/jpeg";
        if (meta != null && meta.contains(";")) {
            String candidate = meta.substring(0, meta.indexOf(';'));
            if (candidate.startsWith("image/")) {
                mime = candidate;
            }
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(base64);
            if (bytes.length == 0 || bytes.length > 20L * 1024 * 1024) {
                throw new BusinessException("图片大小必须在 0~20MB 之间");
            }
            return new ResolvedImage(mime, Base64.getEncoder().encodeToString(bytes));
        } catch (IllegalArgumentException exception) {
            throw new BusinessException("非法的 base64 图片数据");
        }
    }

    private ResolvedImage resolveProxyUrl(String url) {
        String rest = url.substring(PROXY_PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash < 0) {
            throw new BusinessException("非法的图片代理地址（缺少对象键）");
        }
        String bucket = rest.substring(0, slash);
        String objectKey = rest.substring(slash + 1);
        if (objectKey.isBlank() || objectKey.contains("..")) {
            throw new BusinessException("非法的对象键");
        }
        try (InputStream inputStream = objectStorageService.getObject(bucket, objectKey)) {
            byte[] bytes = StreamUtils.copyToByteArray(inputStream);
            return new ResolvedImage(mimeByKey(objectKey), Base64.getEncoder().encodeToString(bytes));
        } catch (IOException exception) {
            throw new BusinessException("读取图片失败: " + exception.getMessage());
        }
    }

    private String mimeByKey(String objectKey) {
        String lower = objectKey.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".bmp")) {
            return "image/bmp";
        }
        return "image/jpeg";
    }
}
