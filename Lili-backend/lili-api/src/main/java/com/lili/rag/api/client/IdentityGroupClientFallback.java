package com.lili.rag.api.client;

import com.lili.rag.api.dto.GroupAccessDTO;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * {@link IdentityGroupClient} 的降级实现。
 * <p>
 * <b>降级方向：拒绝，而不是放行。</b>权限判定失败时若默认放行，等同于 identity-service
 * 一挂全站越权，因此这里一律返回「无权限」。
 * </p>
 */
@Slf4j
@Component
public class IdentityGroupClientFallback implements FallbackFactory<IdentityGroupClient> {

    @Override
    public IdentityGroupClient create(Throwable cause) {
        log.error("identity-service 调用失败，权限判定降级为拒绝: {}", cause.toString());
        return new IdentityGroupClient() {
            @Override
            public GroupAccessDTO getAccess(Long groupId, Long userId) {
                return GroupAccessDTO.denied();
            }

            @Override
            public List<GroupMemberResponse> listMembers(Long groupId) {
                return List.of();
            }

            @Override
            public Boolean isActive(Long groupId) {
                return Boolean.FALSE;
            }
        };
    }
}
