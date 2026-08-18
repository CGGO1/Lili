package com.lili.rag.assistant.controller;

import com.lili.rag.assistant.model.vo.memory.AssistantGroupMemoryVO;
import com.lili.rag.assistant.model.vo.memory.AssistantMemoryPageVO;
import com.lili.rag.assistant.service.AssistantMemoryManagementService;
import com.lili.rag.common.log.OperationLog;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 助手长期记忆管理控制器。
 * <p>提供长期记忆（L3 用户画像 + L2 群组沉淀知识）的查询与删除接口，供前端记忆管理页使用。</p>
 * <ul>
 *   <li>GET /api/assistant/memories - 分页查询当前用户的长期记忆</li>
 *   <li>DELETE /api/assistant/memories/{id} - 删除当前用户的一条长期记忆</li>
 *   <li>GET /api/assistant/memories/groups?groupId= - 查询群组沉淀知识（群组成员）</li>
 *   <li>DELETE /api/assistant/memories/groups/{id} - 删除群组沉淀知识（群组 OWNER / 系统管理员）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/assistant/memories")
@OperationLog
public class AssistantMemoryController {

    private final AssistantMemoryManagementService assistantMemoryManagementService;

    public AssistantMemoryController(AssistantMemoryManagementService assistantMemoryManagementService) {
        this.assistantMemoryManagementService = assistantMemoryManagementService;
    }

    /**
     * 分页查询当前用户的长期记忆列表。
     *
     * @param page 页码，从 1 开始，默认 1
     * @param size 每页条数，默认 50
     * @return 分页结果（按置信度和最近确认时间降序）
     */
    @GetMapping
    public AssistantMemoryPageVO listMemories(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int size
    ) {
        return assistantMemoryManagementService.listCurrentUserMemories(page, size);
    }

    /**
     * 删除当前用户的一条长期记忆（软删除）。
     *
     * @param id 记忆条目主键
     */
    @DeleteMapping("/{id}")
    public void deleteMemory(@PathVariable Long id) {
        assistantMemoryManagementService.deleteMemory(id);
    }

    /**
     * 查询指定群组的沉淀知识（需为群组成员）。
     *
     * @param groupId 知识库组 ID
     * @return 群组记忆条目列表
     */
    @GetMapping("/groups")
    public List<AssistantGroupMemoryVO> listGroupMemories(@RequestParam Long groupId) {
        return assistantMemoryManagementService.listGroupMemories(groupId);
    }

    /**
     * 删除一条群组沉淀知识（需为群组 OWNER 或系统管理员）。
     *
     * @param id 记忆条目主键
     */
    @DeleteMapping("/groups/{id}")
    public void deleteGroupMemory(@PathVariable Long id) {
        assistantMemoryManagementService.deleteGroupMemory(id);
    }
}
