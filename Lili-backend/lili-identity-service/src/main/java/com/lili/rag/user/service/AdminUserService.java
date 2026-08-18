package com.lili.rag.user.service;

import com.lili.rag.auth.security.RefreshTokenService;
import com.lili.rag.auth.service.PasswordHasher;
import com.lili.rag.auth.service.PasswordPolicyValidator;
import com.lili.rag.common.enums.UserStatus;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.user.mapper.UserMapper;
import com.lili.rag.user.model.dto.AdminResetPasswordRequest;
import com.lili.rag.user.model.dto.UpdateProfileRequest;
import com.lili.rag.user.model.dto.UpdateUserStatusRequest;
import com.lili.rag.user.model.entity.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lili.rag.user.model.vo.AdminUserItemResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 管理员用户管理服务。
 */
@Slf4j
@Service
public class AdminUserService {

    private final UserMapper userMapper;
    private final RefreshTokenService refreshTokenService;
    private final UserQueryService userQueryService;
    private final PasswordHasher passwordHasher;
    private final PasswordPolicyValidator passwordPolicyValidator;

    public AdminUserService(
            UserMapper userMapper,
            RefreshTokenService refreshTokenService,
            UserQueryService userQueryService,
            PasswordHasher passwordHasher,
            PasswordPolicyValidator passwordPolicyValidator
    ) {
        this.userMapper = userMapper;
        this.refreshTokenService = refreshTokenService;
        this.userQueryService = userQueryService;
        this.passwordHasher = passwordHasher;
        this.passwordPolicyValidator = passwordPolicyValidator;
    }

    /** 获取所有用户列表 */
    public List<AdminUserItemResponse> listUsers() {
        return userQueryService.listUsers();
    }

    /** 获取单个用户 */
    public AdminUserItemResponse getUser(Long userId) {
        return userQueryService.getUser(requireUserId(userId));
    }

    /** 修改用户状态，禁用时同时吊销其所有 refresh token */
    @Transactional
    public void updateUserStatus(Long userId, UpdateUserStatusRequest request) {
        User user = userMapper.selectById(requireUserId(userId));
        if (user == null) {
            throw new BusinessException("用户不存在");
        }
        user.setStatus(request.status());
        userMapper.updateById(user);
        if (request.status() == UserStatus.DISABLED) {
            refreshTokenService.revokeActiveTokens(userId);
        }
        log.info("管理员修改用户状态: userId={}, status={}", userId, request.status());
    }

    /**
     * 管理员更新指定用户的个人资料。
     * <p>
     * 与个人账户更新逻辑相同，但操作目标由管理员指定。
     */
    @Transactional
    public void updateUserProfile(Long userId, UpdateProfileRequest request) {
        User user = userMapper.selectById(requireUserId(userId));
        if (user == null) {
            throw new BusinessException("用户不存在");
        }

        String newEmail = request.email();
        if (newEmail != null && !newEmail.isBlank() && !newEmail.equals(user.getEmail())) {
            if (userMapper.exists(new LambdaQueryWrapper<User>().eq(User::getEmail, newEmail))) {
                throw new BusinessException("该邮箱已被其他账号使用");
            }
            user.setEmail(newEmail.trim());
        }

        if (request.displayName() != null) {
            user.setDisplayName(request.displayName().trim());
        }
        if (request.avatar() != null) {
            user.setAvatar(request.avatar().trim());
        }
        if (request.phone() != null) {
            user.setPhone(request.phone().trim());
        }
        if (request.bio() != null) {
            user.setBio(request.bio().trim());
        }

        userMapper.updateById(user);
        log.info("管理员更新用户资料: targetUserId={}", userId);
    }

    /**
     * 管理员重置指定用户的登录密码。
     * <p>
     * 不校验旧密码，重置后默认强制该用户在下次登录时修改密码，并吊销其全部 refresh token。
     */
    @Transactional
    public void resetUserPassword(Long userId, AdminResetPasswordRequest request) {
        passwordPolicyValidator.validate(request.newPassword());
        User user = userMapper.selectById(requireUserId(userId));
        if (user == null) {
            throw new BusinessException("用户不存在");
        }

        user.setPasswordHash(passwordHasher.hash(request.newPassword()));
        // 未显式指定时，默认强制下次登录修改密码
        user.setMustChangePassword(request.mustChangePassword() == null || request.mustChangePassword());
        userMapper.updateById(user);
        refreshTokenService.revokeActiveTokens(userId);
        log.info("管理员重置用户密码: targetUserId={}", userId);
    }

    private Long requireUserId(Long userId) {
        if (userId == null || userId <= 0) {
            throw new BusinessException("用户ID非法");
        }
        return userId;
    }
}
