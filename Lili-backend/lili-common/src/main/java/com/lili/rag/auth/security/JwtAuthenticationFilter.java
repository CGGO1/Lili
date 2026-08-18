package com.lili.rag.auth.security;

import com.lili.rag.common.api.ApiResponse;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.common.security.AuthenticatedUser;
import com.lili.rag.common.security.UserContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * JWT 认证过滤器。
 * <p>
 * 从 Authorization 头提取 Bearer token，解析后设置 request attribute 供后续控制器使用。
 * 对 /api/auth/* 路径跳过过滤。
 */
@Slf4j
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";
    /** 无需认证的路径 */
    private static final String LOGIN_PATH = "/api/auth/login";
    private static final String REGISTER_PATH = "/api/auth/register";
    private static final String REFRESH_PATH = "/api/auth/refresh";
    private static final String LOGOUT_PATH = "/api/auth/logout";

    /** 强制改密期间仍允许访问的路径（账号/安全相关 + 侧边栏只读数据） */
    private static final String CHANGE_PASSWORD_PATH = "/api/account/change-password";
    private static final String ACCOUNT_PROFILE_PATH = "/api/account/profile";
    private static final String ACCOUNT_AVATAR_PATH = "/api/account/avatar";
    private static final String GROUPS_MY_PATH = "/api/groups/my";
    private static final String CHAT_UNREAD_PATH = "/api/chat/unread";
    private static final String CHAT_MODELS_PATH = "/api/chat/models";
    private static final String AUTH_PATH_PREFIX = "/api/auth/";
    private static final String FILES_PATH_PREFIX = "/api/files/";

    private final JwtAccessTokenService jwtAccessTokenService;
    private final ObjectMapper objectMapper;

    public JwtAuthenticationFilter(
            JwtAccessTokenService jwtAccessTokenService,
            ObjectMapper objectMapper
    ) {
        this.jwtAccessTokenService = jwtAccessTokenService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization == null) {
            log.debug("请求无 Authorization header: path={}", request.getRequestURI());
            filterChain.doFilter(request, response);
            return;
        }
        String accessToken;
        if (authorization.startsWith(BEARER_PREFIX)) {
            accessToken = authorization.substring(BEARER_PREFIX.length()).trim();
        } else {
            accessToken = authorization.trim();
        }
        if (accessToken.isEmpty()) {
            writeUnauthorized(response, "access token 非法或已过期");
            return;
        }
        try {
            JwtAccessTokenService.AccessTokenClaims claims = jwtAccessTokenService.parse(accessToken);
            log.debug("JWT 认证成功: userId={}, path={}", claims.userId(), request.getRequestURI());
            if (claims.mustChangePassword() && !isPasswordChangeAllowed(request)) {
                writeForbidden(response, "请先修改初始密码后再使用系统");
                return;
            }
            UserContext.set(new AuthenticatedUser(
                    claims.userId(),
                    claims.userCode(),
                    claims.displayName(),
                    claims.systemRole(),
                    claims.mustChangePassword()
            ));
            filterChain.doFilter(request, response);
        } catch (BusinessException exception) {
            log.debug("JWT 认证失败: {} path={}", exception.getMessage(), request.getRequestURI());
            writeUnauthorized(response, exception.getMessage());
        } finally {
            UserContext.clear();
        }
    }

    /** 强制改密白名单：仅放行账号设置与必要的只读导航数据，其余业务接口一律 403 */
    private boolean isPasswordChangeAllowed(HttpServletRequest request) {
        String requestUri = request.getRequestURI();
        if (CHANGE_PASSWORD_PATH.equals(requestUri)
                || ACCOUNT_PROFILE_PATH.equals(requestUri)
                || ACCOUNT_AVATAR_PATH.equals(requestUri)
                || GROUPS_MY_PATH.equals(requestUri)
                || CHAT_UNREAD_PATH.equals(requestUri)
                || CHAT_MODELS_PATH.equals(requestUri)) {
            return true;
        }
        if (requestUri.startsWith(AUTH_PATH_PREFIX)) {
            return true;
        }
        // 文件代理：仅放行 GET（头像/附件读取），上传类操作仍需先改密
        return "GET".equalsIgnoreCase(request.getMethod()) && requestUri.startsWith(FILES_PATH_PREFIX);
    }

    /** 认证白名单路径跳过过滤 */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String requestUri = request.getRequestURI();
        return LOGIN_PATH.equals(requestUri)
                || REGISTER_PATH.equals(requestUri)
                || REFRESH_PATH.equals(requestUri)
                || LOGOUT_PATH.equals(requestUri);
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), new ApiResponse<>(false, null, message));
    }

    private void writeForbidden(HttpServletResponse response, String message) throws IOException {
        response.setStatus(HttpStatus.FORBIDDEN.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), new ApiResponse<>(false, null, message));
    }

}
