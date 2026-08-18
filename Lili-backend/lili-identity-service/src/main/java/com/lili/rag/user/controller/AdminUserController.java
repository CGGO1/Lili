package com.lili.rag.user.controller;

import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.common.log.OperationLog;
import com.lili.rag.user.model.dto.AdminResetPasswordRequest;
import com.lili.rag.user.model.dto.UpdateProfileRequest;
import com.lili.rag.user.model.dto.UpdateUserStatusRequest;
import com.lili.rag.user.model.vo.AdminUserItemResponse;
import com.lili.rag.user.model.vo.AvatarUploadResponse;
import com.lili.rag.user.service.AdminUserService;
import com.lili.rag.user.service.AvatarService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 管理员用户管理控制器，仅系统管理员可访问。
 */
@OperationLog
@RestController
@RequestMapping("/api/admin/users")
public class AdminUserController {

    private final CurrentUserService currentUserService;
    private final AdminUserService adminUserService;
    private final AvatarService avatarService;

    public AdminUserController(
            CurrentUserService currentUserService,
            AdminUserService adminUserService,
            AvatarService avatarService
    ) {
        this.currentUserService = currentUserService;
        this.adminUserService = adminUserService;
        this.avatarService = avatarService;
    }

    /** 获取全部用户列表 */
    @GetMapping
    public ApiResponse<List<AdminUserItemResponse>> listUsers() {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(adminUserService.listUsers());
    }

    /** 根据 ID 获取单个用户 */
    @GetMapping("/{userId}")
    public ApiResponse<AdminUserItemResponse> getUser(@PathVariable Long userId) {
        currentUserService.requireSystemAdmin();
        return ApiResponse.success(adminUserService.getUser(userId));
    }

    /** 修改用户状态（启用/禁用） */
    @PatchMapping("/{userId}/status")
    public ApiResponse<Void> updateUserStatus(@PathVariable Long userId,@Valid @RequestBody UpdateUserStatusRequest request) {
        currentUserService.requireSystemAdmin();
        adminUserService.updateUserStatus(userId, request);
        return ApiResponse.success(null);
    }

    /** 管理员更新指定用户的个人资料，但仅能修改自己的资料 */
    @PutMapping("/{userId}/profile")
    public ApiResponse<Void> updateUserProfile(@PathVariable Long userId,
                                               @Valid @RequestBody UpdateProfileRequest request) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireSystemAdmin();
        if (!currentUser.userId().equals(userId)) {
            throw new BusinessException("管理员只能修改自己的个人资料");
        }
        adminUserService.updateUserProfile(userId, request);
        return ApiResponse.success(null);
    }

    /** 管理员重置指定用户的登录密码 */
    @PostMapping("/{userId}/password")
    public ApiResponse<Void> resetUserPassword(@PathVariable Long userId,
                                               @Valid @RequestBody AdminResetPasswordRequest request) {
        currentUserService.requireSystemAdmin();
        adminUserService.resetUserPassword(userId, request);
        return ApiResponse.success(null);
    }

    /** 管理员上传指定用户的头像，但仅能修改自己的头像 */
    @PostMapping(path = "/{userId}/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AvatarUploadResponse> uploadUserAvatar(@PathVariable Long userId,
                                                              @RequestParam("file") MultipartFile file) {
        CurrentUserService.CurrentUser currentUser = currentUserService.requireSystemAdmin();
        if (!currentUser.userId().equals(userId)) {
            throw new BusinessException("管理员只能修改自己的头像");
        }
        String avatarUrl = avatarService.uploadAvatar(userId, file);
        return ApiResponse.success(new AvatarUploadResponse(avatarUrl));
    }

}
