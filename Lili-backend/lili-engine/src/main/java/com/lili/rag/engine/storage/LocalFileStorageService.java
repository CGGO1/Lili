package com.lili.rag.engine.storage;

import com.lili.rag.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.UUID;

/**
 * 基于本地磁盘的文件存储实现，是项目默认且唯一的文件存储方案。
 * <p>
 * 目录结构为 {@code <root-dir>/<bucket>/<objectKey>}，与对象存储的「桶 + 对象键」模型一一对应，
 * 因此所有依赖 {@link ObjectStorageService} 的业务代码无需改动。
 * <p>
 * <b>多服务共享：</b>本项目各微服务均以独立进程运行在宿主机上，必须指向同一个根目录。
 * 默认使用 {@code E:/ai_knowledge-base/docker/data/files}（项目内 E 盘，与向量数据目录同级），
 * 也可通过 {@code storage.local.root-dir} / 环境变量 {@code LILI_STORAGE_DIR} 覆盖。
 * <b>若将来把服务拆分到不同机器，需改用共享磁盘（NFS/SMB）或 S3 兼容存储。</b>
 * <p>
 * <b>安全：</b>所有路径在解析后都会校验是否仍位于 bucket 目录内，防止 objectKey 中的
 * {@code ..} 或反斜杠造成路径穿越。
 *
 * @author Lili-RAG Team
 * @see ObjectStorageService 服务契约接口
 */
@Service
@Slf4j
public class LocalFileStorageService implements ObjectStorageService {

    /** 默认存储根目录：项目内 E 盘数据目录，保证各服务默认指向同一位置（与 application.yml 默认值一致） */
    private static final String DEFAULT_ROOT_DIR = "E:/ai_knowledge-base/docker/data/files";

    /** 本地存储根目录（绝对路径，构造时已确保存在） */
    private final Path rootDir;

    /** 默认「桶」名，对应根目录下的子目录 */
    private final String bucket;

    public LocalFileStorageService(Environment environment) {
        String configured = environment.getProperty("storage.local.root-dir", "");
        this.rootDir = (StringUtils.hasText(configured)
                ? Paths.get(configured.trim())
                : Paths.get(DEFAULT_ROOT_DIR))
                .toAbsolutePath().normalize();
        this.bucket = environment.getProperty("storage.local.bucket", "lili-rag-documents");
        try {
            Files.createDirectories(this.rootDir);
        } catch (IOException exception) {
            throw new BusinessException("本地存储根目录不可用: " + this.rootDir, exception);
        }
        if (!Files.isWritable(this.rootDir)) {
            throw new BusinessException("本地存储根目录不可写: " + this.rootDir);
        }
        log.info("本地文件存储已初始化: rootDir={}, defaultBucket={}", this.rootDir, this.bucket);
    }

    @Override
    public String getDefaultBucket() {
        return bucket;
    }

    @Override
    public InputStream getObject(String bucket, String objectKey) {
        Path target = resolve(bucket, objectKey);
        if (!Files.isRegularFile(target)) {
            throw new BusinessException("本地文件不存在: " + target);
        }
        try {
            return Files.newInputStream(target);
        } catch (IOException exception) {
            throw new BusinessException("本地文件读取失败: " + target, exception);
        }
    }

    @Override
    public void putObject(String bucket, String objectKey, InputStream inputStream,
                          long objectSize, String contentType) {
        Path target = resolve(bucket, objectKey);
        try {
            Files.createDirectories(target.getParent());
            // 输入流由调用方关闭，此处不接管
            Files.copy(inputStream, target, StandardCopyOption.REPLACE_EXISTING);
            log.debug("写入本地文件: path={}, size={}, contentType={}", target, objectSize, contentType);
        } catch (IOException exception) {
            throw new BusinessException("本地文件写入失败: " + target, exception);
        }
    }

    @Override
    public void composeObject(String bucket, String targetObjectKey,
                              List<String> sourceObjectKeys, String contentType) {
        if (sourceObjectKeys == null || sourceObjectKeys.isEmpty()) {
            throw new BusinessException("合并文件失败: 源对象列表不能为空");
        }
        Path target = resolve(bucket, targetObjectKey);
        // 先写临时文件再原子替换：避免合并中途失败留下半截文件，也避免目标与源同名的场景
        Path tmp = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            try (OutputStream outputStream = Files.newOutputStream(tmp)) {
                for (String sourceKey : sourceObjectKeys) {
                    Path source = resolve(bucket, sourceKey);
                    try (InputStream inputStream = Files.newInputStream(source)) {
                        inputStream.transferTo(outputStream);
                    }
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            log.debug("合并本地文件: path={}, sourceCount={}, contentType={}",
                    target, sourceObjectKeys.size(), contentType);
        } catch (IOException exception) {
            throw new BusinessException("合并本地文件失败: " + target, exception);
        } finally {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException cleanupException) {
                log.warn("清理合并临时文件失败: {}", tmp, cleanupException);
            }
        }
    }

    @Override
    public void deleteObject(String bucket, String objectKey) {
        Path target = resolve(bucket, objectKey);
        try {
            Files.deleteIfExists(target);
        } catch (IOException exception) {
            throw new BusinessException("删除本地文件失败: " + target, exception);
        }
    }

    /**
     * 本地存储没有「预签名 URL」概念，返回后端文件代理接口的相对地址。
     * <p>
     * 访问控制由 {@code GET /api/files/{bucket}/**} 负责（头像/聊天图片匿名可读，
     * 其余文件要求登录），因此不要把这个 URL 当作可对外直接分享的临时授权链接。
     * 当前业务代码没有调用本方法，保留它是为了满足接口契约并便于将来接入外部预览服务。
     */
    @Override
    public String getPresignedObjectUrl(String bucket, String objectKey, int expiryMinutes) {
        resolve(bucket, objectKey);
        return "/api/files/" + bucket + "/" + objectKey;
    }

    /**
     * 把「桶 + 对象键」解析为安全的绝对路径。
     *
     * @throws BusinessException 参数为空、或解析后的路径逃逸出 bucket 目录时
     */
    private Path resolve(String bucket, String objectKey) {
        if (!StringUtils.hasText(bucket) || !StringUtils.hasText(objectKey)) {
            throw new BusinessException("存储参数不合法: bucket / objectKey 不能为空");
        }
        Path base = rootDir.resolve(bucket).normalize();
        Path target = base.resolve(objectKey).normalize();
        if (!base.startsWith(rootDir) || base.equals(rootDir)
                || !target.startsWith(base) || target.equals(base)) {
            throw new BusinessException("非法的存储路径: bucket=" + bucket + ", objectKey=" + objectKey);
        }
        return target;
    }
}
