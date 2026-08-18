package com.lili.rag.graph.service;

import com.lili.rag.graph.model.DocGraphInfo;
import com.lili.rag.graph.model.EntityNode;
import com.lili.rag.graph.model.ExtractRequest;
import com.lili.rag.graph.model.GraphData;
import com.lili.rag.graph.model.GraphStats;
import com.lili.rag.graph.model.GroupInfo;
import com.lili.rag.graph.model.Relation;

import java.util.List;

/**
 * 知识图谱服务：实体/关系的读写、可视化数据输出与文本/文档抽取。
 */
public interface GraphService {

    /** 批量写入实体节点 */
    void upsertEntities(List<EntityNode> entities);

    /** 批量写入关系（source/target 须为同 group 内已存在的实体名） */
    void upsertRelations(List<Relation> relations);

    /** 按 group 查询可视化图谱数据（分组级汇总，兼容旧数据） */
    GraphData query(String groupId, int limit);

    /** 按 group 统计 */
    GraphStats stats(String groupId);

    /** 从文本抽取实体与关系并落库，返回构建后的图谱数据（规则/LLM 文本模式） */
    GraphData extractAndBuild(ExtractRequest request);

    /** 列出所有分组（含各分组节点数） */
    List<GroupInfo> groups();

    /** 对指定文档全文做 LLM 抽取并生成该文档的图谱（按 fileName 命名），返回该文档图谱 */
    GraphData extractDocument(Long docId, Long groupId);

    /** 查询某协作小组下某文档的图谱 */
    GraphData documentGraph(Long groupId, Long docId);

    /** 列出某协作小组下已生成图谱的文档（按文件名） */
    List<DocGraphInfo> listDocuments(Long groupId);

    /** 清空某 group 的图谱 */
    void clear(String groupId);
}
