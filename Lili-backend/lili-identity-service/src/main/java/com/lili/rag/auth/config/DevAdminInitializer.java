package com.lili.rag.auth.config;

import com.lili.rag.auth.service.PasswordHasher;
import com.lili.rag.common.enums.SystemRole;
import com.lili.rag.common.enums.UserStatus;
import com.lili.rag.user.mapper.UserMapper;
import com.lili.rag.user.model.entity.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 仅在 dev 环境确保一个可预测的管理员账号存在，避免本地调试还要额外手工开户。
 * <p>
 * 通过 {@code lili.rag.dev-admin.*} 配置项自定义账号信息。
 */
@Slf4j
@Component
@Profile("dev")
public class DevAdminInitializer implements ApplicationRunner {

    private final UserMapper userMapper;
    private final PasswordHasher passwordHasher;
    private final String username;
    private final String email;
    private final String displayName;
    private final String password;
    private final String userCode;

    public DevAdminInitializer(
            UserMapper userMapper,
            PasswordHasher passwordHasher,
            @Value("${lili.rag.dev-admin.username:admin}") String username,
            @Value("${lili.rag.dev-admin.email:admin@local.lili-rag.test}") String email,
            @Value("${lili.rag.dev-admin.display-name:开发环境管理员}") String displayName,
            @Value("${lili.rag.dev-admin.password:Admin@123456}") String password,
            @Value("${lili.rag.dev-admin.user-code:admin}") String userCode
    ) {
        this.userMapper = userMapper;
        this.passwordHasher = passwordHasher;
        this.username = username.trim();
        this.email = email.trim();
        this.displayName = displayName.trim();
        this.password = password;
        this.userCode = userCode.trim();
    }

    /** 启动时检查管理员账号，不存在则创建，存在则更新密码 */
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        User existing = userMapper.selectOne(
                new LambdaQueryWrapper<User>()
                        .eq(User::getUsername, username)
                        .last("order by id limit 1")
        );
        if (existing == null) {
            User user = new User();
            user.setUserCode(userCode);
            user.setUsername(username);
            user.setEmail(email);
            user.setDisplayName(displayName);
            user.setPasswordHash(passwordHasher.hash(password));
            user.setSystemRole(SystemRole.ADMIN);
            user.setStatus(UserStatus.ACTIVE);
            // 首次创建的管理员使用默认口令，强制下次登录修改
            user.setMustChangePassword(true);
            userMapper.insert(user);
            log.info("Dev admin initialized. username={}", username);
            return;
        }
        existing.setEmail(email);
        existing.setDisplayName(displayName);
        existing.setPasswordHash(passwordHasher.hash(password));
        existing.setSystemRole(SystemRole.ADMIN);
        existing.setStatus(UserStatus.ACTIVE);
        existing.setMustChangePassword(false);
        userMapper.updateById(existing);
        log.info("Dev admin refreshed. username={}", username);
    }
}
