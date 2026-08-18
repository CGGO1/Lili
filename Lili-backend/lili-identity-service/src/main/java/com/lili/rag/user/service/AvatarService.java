package com.lili.rag.user.service;

import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.engine.storage.ObjectStorageService;
import com.lili.rag.user.mapper.UserMapper;
import com.lili.rag.user.model.entity.User;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.UUID;

/**
 * 头像上传服务，将头像文件存储到对象存储并在用户表中记录 URL。
 */
@Slf4j
@Service
public class AvatarService {

    private static final String AVATAR_FOLDER = "avatars/";
    private static final long MAX_AVATAR_SIZE = 2 * 1024 * 1024; // 2MB
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp"
    );

    private final ObjectStorageService objectStorageService;
    private final UserMapper userMapper;

    public AvatarService(ObjectStorageService objectStorageService, UserMapper userMapper) {
        this.objectStorageService = objectStorageService;
        this.userMapper = userMapper;
    }

    /**
     * 为指定用户上传头像并更新用户头像 URL。
     *
     * @param userId 目标用户 ID
     * @param file   头像文件
     * @return 头像访问 URL（相对路径，通过 /api/files 代理访问）
     */
    @Transactional
    public String uploadAvatar(Long userId, MultipartFile file) {
        validateAvatarFile(file);

        String bucket = objectStorageService.getDefaultBucket();
        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "avatar";
        String ext = extractExtension(originalName);
        String objectKey = AVATAR_FOLDER + userId + "/" + UUID.randomUUID() + ext;

        try (InputStream inputStream = file.getInputStream()) {
            objectStorageService.putObject(bucket, objectKey, inputStream, file.getSize(), file.getContentType());
        } catch (IOException e) {
            throw new BusinessException("读取头像文件失败: " + e.getMessage());
        }

        String avatarUrl = "/api/files/" + bucket + "/" + objectKey;
        User user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        user.setAvatar(avatarUrl);
        userMapper.updateById(user);

        log.info("头像上传成功: userId={}, objectKey={}", userId, objectKey);
        return avatarUrl;
    }

    private void validateAvatarFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException("请选择要上传的头像");
        }
        if (file.getSize() > MAX_AVATAR_SIZE) {
            throw new BusinessException("头像大小不能超过 2MB");
        }
        String contentType = file.getContentType();
        if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType.toLowerCase())) {
            throw new BusinessException("仅支持 JPG、PNG、GIF、WebP 格式的图片");
        }
    }

    private String extractExtension(String filename) {
        int dotIndex = filename.lastIndexOf('.');
        return dotIndex >= 0 && dotIndex < filename.length() - 1
                ? filename.substring(dotIndex)
                : ".png";
    }
}
