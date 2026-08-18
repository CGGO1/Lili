package com.lili.rag.api.client;

import com.lili.rag.api.ServiceNames;
import com.lili.rag.api.dto.GroupAccessDTO;
import com.lili.rag.group.model.vo.GroupMemberResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * 群组能力的对内契约，由 identity-service 实现。
 * <p>
 * 调用方：knowledge-service（文档权限判定）、qa-service（问答前的群组可读校验）。
 * </p>
 */
@FeignClient(
        name = ServiceNames.IDENTITY,
        contextId = "identityGroupClient",
        path = "/internal/groups",
        fallbackFactory = IdentityGroupClientFallback.class
)
public interface IdentityGroupClient {

    /**
     * 查询某用户对某群组的访问权限全景。
     *
     * @param groupId 群组 ID
     * @param userId  用户 ID
     * @return 权限视图；群组不存在或用户非成员时各布尔位为 false
     */
    @GetMapping("/{groupId}/access")
    GroupAccessDTO getAccess(@PathVariable("groupId") Long groupId,
                             @RequestParam("userId") Long userId);

    /**
     * 查询群组成员列表。
     *
     * @param groupId 群组 ID
     * @return 成员列表，群组不存在时为空列表
     */
    @GetMapping("/{groupId}/members")
    List<GroupMemberResponse> listMembers(@PathVariable("groupId") Long groupId);

    /**
     * 批量判断群组是否存在且可用。
     *
     * @param groupId 群组 ID
     * @return true 表示群组有效
     */
    @GetMapping("/{groupId}/active")
    Boolean isActive(@PathVariable("groupId") Long groupId);
}
