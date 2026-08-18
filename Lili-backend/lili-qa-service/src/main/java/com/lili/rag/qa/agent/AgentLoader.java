package com.lili.rag.qa.agent;

import org.springframework.core.io.Resource;
import org.yaml.snakeyaml.Yaml;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Agent Markdown 加载器。
 *
 * <p>解析带有 YAML frontmatter 的 Markdown 文件，提取：</p>
 * <ul>
 *   <li>frontmatter 中的 name/emoji/vibe/division/services/redLines</li>
 *   <li>正文中按 {@code ## 标题} 分节的段落</li>
 * </ul>
 */
public class AgentLoader {

    private final Yaml yaml = new Yaml();

    /**
     * 从 classpath 资源加载 agent。
     *
     * @param resource Spring Resource
     * @return 解析后的 AgentDefinition
     */
    public AgentDefinition load(Resource resource) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            List<String> lines = reader.lines().collect(Collectors.toList());
            return parse(resource.getDescription(), lines);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load agent from " + resource, e);
        }
    }

    @SuppressWarnings("unchecked")
    private AgentDefinition parse(String source, List<String> lines) {
        if (lines.isEmpty() || !"---".equals(lines.get(0).trim())) {
            throw new IllegalArgumentException("Agent file must start with YAML frontmatter fence '---': " + source);
        }

        int fenceEnd = -1;
        for (int i = 1; i < lines.size(); i++) {
            if ("---".equals(lines.get(i).trim())) {
                fenceEnd = i;
                break;
            }
        }
        if (fenceEnd == -1) {
            throw new IllegalArgumentException("Agent file frontmatter not closed with '---': " + source);
        }

        String frontmatter = String.join("\n", lines.subList(1, fenceEnd));
        Map<String, Object> meta = yaml.load(frontmatter);
        if (meta == null) {
            meta = Map.of();
        }

        List<String> bodyLines = lines.subList(fenceEnd + 1, lines.size());
        Map<String, String> sections = parseSections(bodyLines);

        return new AgentDefinition(
                stringValue(meta.get("name")),
                stringValue(meta.get("emoji")),
                stringValue(meta.get("vibe")),
                stringValue(meta.get("division")),
                stringList(meta.get("services")),
                stringList(meta.get("redLines")),
                sections
        );
    }

    private Map<String, String> parseSections(List<String> bodyLines) {
        Map<String, String> sections = new LinkedHashMap<>();
        String currentSection = null;
        StringBuilder currentContent = new StringBuilder();

        for (String line : bodyLines) {
            if (line.startsWith("## ")) {
                if (currentSection != null) {
                    sections.put(currentSection, currentContent.toString().trim());
                }
                currentSection = line.substring(3).trim();
                currentContent = new StringBuilder();
            } else if (currentSection != null) {
                currentContent.append(line).append("\n");
            }
        }
        if (currentSection != null) {
            sections.put(currentSection, currentContent.toString().trim());
        }
        return sections;
    }

    private String stringValue(Object value) {
        return value instanceof String s ? s : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> stringList(Object value) {
        if (value instanceof List<?> list) {
            List<String> result = new ArrayList<>(list.size());
            for (Object item : list) {
                result.add(item == null ? "" : item.toString());
            }
            return result;
        }
        return List.of();
    }
}
