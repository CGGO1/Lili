package com.lili.rag.user.service;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.auth.security.RefreshTokenService;
import com.lili.rag.auth.service.PasswordHasher;
import com.lili.rag.auth.service.PasswordPolicyValidator;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.user.mapper.UserMapper;
import com.lili.rag.user.model.dto.ChangePasswordRequest;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.lili.rag.user.model.dto.UpdateProfileRequest;
import com.lili.rag.user.model.entity.User;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 个人账户服务，处理修改密码等。
 */
@Slf4j
@Service
public class AccountService {

    private final UserMapper userMapper;
    private final PasswordHasher passwordHasher;
    private final PasswordPolicyValidator passwordValidator;
    private final RefreshTokenService refreshTokenService;

    public AccountService(UserMapper userMapper, PasswordHasher passwordHasher,
                          PasswordPolicyValidator passwordValidator, RefreshTokenService refreshTokenService) {
        this.userMapper = userMapper;
        this.passwordHasher = passwordHasher;
        this.passwordValidator = passwordValidator;
        this.refreshTokenService = refreshTokenService;
    }

    /**
     * 修改密码：校验当前密码正确性 + 新密码复杂度，更新后吊销所有 refresh token。
     */
    @Transactional
    public void changePassword(CurrentUserService.CurrentUser currentUser, ChangePasswordRequest request) {
        passwordValidator.validate(request.newPassword());
        User user = userMapper.selectById(currentUser.userId());
        if (user == null || user.getPasswordHash() == null) {
            throw new BusinessException("用户不存在");
        }
        if (!passwordHasher.matches(request.currentPassword(), user.getPasswordHash())) {
            throw new BusinessException("当前密码不正确");
        }
        if (request.currentPassword().equals(request.newPassword())) {
            throw new BusinessException("新密码不能与当前密码相同");
        }
        user.setPasswordHash(passwordHasher.hash(request.newPassword()));
        user.setMustChangePassword(false);
        int updated = userMapper.updateById(user);
        if (updated == 0) {
            throw new BusinessException("用户不存在");
        }
        refreshTokenService.revokeActiveTokens(currentUser.userId());
        log.info("密码修改成功: userId={}", currentUser.userId());
    }

    /**
     * 更新当前登录用户的个人资料。
     * <p>
     * 允许更新昵称、头像、邮箱、手机号和简介；邮箱若变更需保证全局唯一。
     */
    @Transactional
    public void updateProfile(CurrentUserService.CurrentUser currentUser, UpdateProfileRequest request) {
        User user = userMapper.selectById(currentUser.userId());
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

        int updated = userMapper.updateById(user);
        if (updated == 0) {
            throw new BusinessException("用户不存在");
        }
        log.info("个人资料更新成功: userId={}", currentUser.userId());
    }
}
