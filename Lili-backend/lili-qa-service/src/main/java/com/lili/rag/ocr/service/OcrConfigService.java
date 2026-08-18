package com.lili.rag.ocr.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lili.rag.common.exception.BusinessException;
import com.lili.rag.ocr.mapper.OcrFieldDefMapper;
import com.lili.rag.ocr.mapper.OcrPromptTemplateMapper;
import com.lili.rag.ocr.mapper.OcrRecogTypeMapper;
import com.lili.rag.ocr.mapper.OcrSchemaMapper;
import com.lili.rag.ocr.model.entity.OcrFieldDefEntity;
import com.lili.rag.ocr.model.entity.OcrPromptTemplateEntity;
import com.lili.rag.ocr.model.entity.OcrRecogTypeEntity;
import com.lili.rag.ocr.model.entity.OcrSchemaEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/** OCR 配置解析：识别类型/输出结构/Prompt 模板/字段池。 */
@Service
public class OcrConfigService {

    private final OcrRecogTypeMapper recogTypeMapper;
    private final OcrSchemaMapper schemaMapper;
    private final OcrPromptTemplateMapper promptTemplateMapper;
    private final OcrFieldDefMapper fieldDefMapper;
    private final ObjectMapper objectMapper;

    public OcrConfigService(
            OcrRecogTypeMapper recogTypeMapper,
            OcrSchemaMapper schemaMapper,
            OcrPromptTemplateMapper promptTemplateMapper,
            OcrFieldDefMapper fieldDefMapper,
            ObjectMapper objectMapper) {
        this.recogTypeMapper = recogTypeMapper;
        this.schemaMapper = schemaMapper;
        this.promptTemplateMapper = promptTemplateMapper;
        this.fieldDefMapper = fieldDefMapper;
        this.objectMapper = objectMapper;
    }

    public OcrRecogTypeEntity resolveType(String typeCode) {
        OcrRecogTypeEntity type = recogTypeMapper.selectByCode(typeCode);
        if (type == null) {
            throw new BusinessException("识别类型不存在: " + typeCode);
        }
        if (type.getStatus() == null || type.getStatus() != 1) {
            throw new BusinessException("识别类型已禁用: " + typeCode);
        }
        return type;
    }

    public OcrSchemaEntity resolveSchema(OcrRecogTypeEntity type, String schemaCode) {
        if (StringUtils.hasText(schemaCode)) {
            OcrSchemaEntity schema = schemaMapper.selectByRecogTypeIdAndCode(type.getId(), schemaCode);
            if (schema == null) {
                throw new BusinessException("输出结构不存在: " + schemaCode);
            }
            return schema;
        }
        if (type.getDefaultSchemaId() != null) {
            OcrSchemaEntity schema = schemaMapper.selectById(type.getDefaultSchemaId());
            if (schema != null) {
                return schema;
            }
        }
        OcrSchemaEntity schema = schemaMapper.selectDefaultByRecogTypeId(type.getId());
        if (schema == null) {
            throw new BusinessException("识别类型未配置默认输出结构: " + type.getTypeCode());
        }
        return schema;
    }

    public OcrPromptTemplateEntity resolvePromptTemplate(OcrRecogTypeEntity type, Long promptTemplateId) {
        if (promptTemplateId != null) {
            OcrPromptTemplateEntity template = promptTemplateMapper.selectById(promptTemplateId);
            if (template == null) {
                throw new BusinessException("Prompt 模板不存在: " + promptTemplateId);
            }
            return template;
        }
        if (type.getDefaultPromptId() != null) {
            OcrPromptTemplateEntity template = promptTemplateMapper.selectById(type.getDefaultPromptId());
            if (template != null) {
                return template;
            }
        }
        OcrPromptTemplateEntity template = promptTemplateMapper.selectDefaultByRecogTypeId(type.getId());
        if (template == null) {
            throw new BusinessException("识别类型未配置默认 Prompt 模板: " + type.getTypeCode());
        }
        return template;
    }

    public List<OcrFieldDefEntity> resolveFieldDefs(Long recogTypeId) {
        return fieldDefMapper.selectByRecogTypeId(recogTypeId);
    }

    /** 从 schema_content 提取 fieldCodes 列表（兼容缺省）。 */
    public List<String> extractFieldCodes(OcrSchemaEntity schema) {
        try {
            if (StringUtils.hasText(schema.getSchemaContent())) {
                JsonNode node = objectMapper.readTree(schema.getSchemaContent());
                JsonNode codes = node.path("fieldCodes");
                if (codes.isArray()) {
                    List<String> result = new java.util.ArrayList<>();
                    codes.forEach(c -> result.add(c.asText()));
                    return result;
                }
            }
        } catch (Exception e) {
            // 结构定义损坏时退化为空列表，由字段池兜底
        }
        return List.of();
    }

    public OcrRecogTypeEntity getTypeById(Long id) {
        return recogTypeMapper.selectById(id);
    }
}
