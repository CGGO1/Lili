package com.lili.rag.qa.agent;

import jakarta.annotation.PostConstruct;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Agent 提示词提供者。
 *
 * <p>加载 agents/ 下的 agent 定义，并为 QA、流式问答、助手等场景
 * 提供渲染后的提示词片段。</p>
 *
 * <p>当前为静态加载（启动时初始化）；后续可扩展为按 knowledge group 动态选择 agent。</p>
 */
@Component
public class AgentPromptProvider {

    private final AgentLoader agentLoader = new AgentLoader();
    private AgentDefinition qaAgent;
    private AgentDefinition assistantAgent;

    @PostConstruct
    public void init() {
        this.qaAgent = agentLoader.load(new ClassPathResource("agents/qa/default-qa-agent.md"));
        this.assistantAgent = agentLoader.load(new ClassPathResource("agents/assistant/default-assistant-agent.md"));
    }

    /**
     * QA 系统提示词：行业领域约束。
     */
    public String getQaDomainConstraints() {
        return section(qaAgent, "Domain Constraints");
    }

    /**
     * QA 系统提示词：准确性红线。
     */
    public String getQaAccuracyRedLines() {
        return section(qaAgent, "Accuracy Red Lines");
    }

    /**
     * QA 用户提示词：行业准确性要求。
     */
    public String getQaUserAccuracyRequirements() {
        return section(qaAgent, "User Accuracy Requirements");
    }

    /**
     * 流式问答的 SystemMessage 行业锚定段落。
     */
    public String getQaStreamingAnchor() {
        return section(qaAgent, "Streaming Anchor");
    }

    /**
     * 助手「厘里」的行业领域专业知识段落。
     */
    public String getAssistantDomainExpertise() {
        return section(assistantAgent, "Domain Expertise");
    }

    /**
     * 获取当前加载的 QA agent 元信息（供日志/调试）。
     */
    public AgentDefinition getQaAgent() {
        return qaAgent;
    }

    /**
     * 获取当前加载的助手 agent 元信息（供日志/调试）。
     */
    public AgentDefinition getAssistantAgent() {
        return assistantAgent;
    }

    private String section(AgentDefinition agent, String name) {
        String content = agent.sections().get(name);
        if (content == null || content.isBlank()) {
            throw new IllegalStateException(
                    "Agent [" + agent.name() + "] missing required section: " + name);
        }
        return content;
    }
}
