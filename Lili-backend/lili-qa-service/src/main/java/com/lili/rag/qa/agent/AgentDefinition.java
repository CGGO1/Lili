package com.lili.rag.qa.agent;

import java.util.List;
import java.util.Map;

/**
 * Agent 定义（frontmatter + 分节正文）。
 *
 * <p>参考 agency-agents 的数据模型：每个 agent 是一个 Markdown 文件，
 * YAML frontmatter 描述元信息，正文按 ## 标题分节。</p>
 *
 * @param name     智能体名称
 * @param emoji    图标
 * @param vibe     性格/风格
 * @param division 所属领域（对应 agents/divisions.json）
 * @param services 能力列表
 * @param redLines 准确性红线
 * @param sections 正文分节，key 为 ## 标题，value 为标题下内容
 */
public record AgentDefinition(
        String name,
        String emoji,
        String vibe,
        String division,
        List<String> services,
        List<String> redLines,
        Map<String, String> sections) {
}
