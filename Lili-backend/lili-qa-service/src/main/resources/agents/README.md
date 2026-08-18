# Lili Agent 目录

本目录按 [agency-agents](https://github.com/msitarzewski/agency-agents) 的 frontmatter + division + gates 模式组织智能体定义，供 Lili QA 与 Assistant 模块动态加载。

## 目录结构

```
agents/
  divisions.json              # 部门/领域目录
  qa/
    default-qa-agent.md       # 知识库问答默认智能体
  assistant/
    default-assistant-agent.md # 助手「厘里」默认智能体
```

## Agent 文件格式

每个 `.md` 文件包含 YAML frontmatter + Markdown 正文：

```markdown
---
name: 智能体名称
emoji: 👔
vibe: 性格描述
division: 所属领域（对应 divisions.json 的 key）
services:
  - 能力 1
  - 能力 2
red_lines:
  - 红线 1
  - 红线 2
---

## Domain Constraints
领域约束...

## Accuracy Red Lines
准确性红线...

## User Accuracy Requirements
用户侧准确性要求...

## Streaming Anchor
流式回答锚定句...
```

## 当前挂载

- **default-qa-agent.md** → `qa-service` 的系统提示词与用户提示词（`AgentPromptProvider`）
- **default-assistant-agent.md** → `AssistantPromptContextBuilder` 的「厘里」行业领域段落

## 后续扩展

1. **按群组动态挂载**：在 `groups` 表增加 `agent_key` 字段，`AgentPromptProvider` 根据 `groupId` 加载不同 agent。
2. **Gates**：在 `agents/gates/` 下放置评测规则（忠实度、答案相关性等），由 `qa-eval` 模块加载做回归闸门。
3. **更多行业**：新增 `divisions.json` 条目 + `agents/<division>/` 目录即可。
