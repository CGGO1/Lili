package com.lili.rag.user.controller;

import com.lili.rag.auth.CurrentUserService;
import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.log.OperationLog;
import com.lili.rag.user.model.dto.ChangePasswordRequest;
import com.lili.rag.user.model.dto.UpdateProfileRequest;
import com.lili.rag.user.model.vo.AvatarUploadResponse;
import com.lili.rag.user.service.AccountService;
import com.lili.rag.user.service.AvatarService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 个人账户控制器，提供修改密码等接口。
 */
@OperationLog
@RestController
@RequestMapping("/api/account")
public class AccountController {

    private final AccountService accountService;
    private final AvatarService avatarService;
    private final CurrentUserService currentUserService;

    public AccountController(AccountService accountService, AvatarService avatarService,
                             CurrentUserService currentUserService) {
        this.accountService = accountService;
        this.avatarService = avatarService;
        this.currentUserService = currentUserService;
    }

    /** 修改当前登录用户的密码 */
    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        accountService.changePassword(currentUserService.getRequiredCurrentUser(), request);
        return ApiResponse.success(null);
    }

    /** 更新当前登录用户的个人资料 */
    @PutMapping("/profile")
    public ApiResponse<Void> updateProfile(@Valid @RequestBody UpdateProfileRequest request) {
        accountService.updateProfile(currentUserService.getRequiredCurrentUser(), request);
        return ApiResponse.success(null);
    }

    /** 上传当前登录用户的头像 */
    @PostMapping(path = "/avatar", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<AvatarUploadResponse> uploadAvatar(@RequestParam("file") MultipartFile file) {
        CurrentUserService.CurrentUser currentUser = currentUserService.getRequiredCurrentUser();
        String avatarUrl = avatarService.uploadAvatar(currentUser.userId(), file);
        return ApiResponse.success(new AvatarUploadResponse(avatarUrl));
    }
}
