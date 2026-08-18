package com.lili.rag.graph.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lili.rag.document.model.entity.DocumentEntity;
import com.lili.rag.graph.llm.LlmGraphExtractor;
import com.lili.rag.graph.mapper.DocumentChunkReadMapper;
import com.lili.rag.graph.mapper.DocumentReadMapper;
import com.lili.rag.graph.model.*;
import com.lili.rag.graph.neo4j.Neo4jRestClient;
import com.lili.rag.ingestion.model.entity.DocumentChunkEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 图谱读写实现：通过 Neo4j HTTP 事务 API 执行 Cypher。
 * <p>
 * 实体节点标签统一为 {@code Entity}，关系类型统一为 {@code REL}（语义类型存于关系属性）。
 * 图谱按「协作小组(groupId) + 文档(documentId/fileName)」隔离：每个文档生成一张以其文件名命名的图。
 * 抽取支持 LLM（智谱 GLM，对文档全文）与规则（中文词共现占位）两种方式。
 * </p>
 */
@Service
public class GraphServiceImpl implements GraphService {

    private static final Logger log = LoggerFactory.getLogger(GraphServiceImpl.class);

    private final Neo4jRestClient neo4j;
    private final LlmGraphExtractor llm;
    private final DocumentChunkReadMapper chunkMapper;
    private final DocumentReadMapper docMapper;

    private static final Pattern CN_WORD = Pattern.compile("[\\u4e00-\\u9fa5]{2,8}");
    private static final Pattern QUOTED = Pattern.compile("[\"“”‘’]([^\"“”‘’]{1,12})[\"“”‘’]");

    /** 明显非实体的功能词 / 动词 / 形容词 / 量词 / 连接词，规则模式抽取时直接丢弃 */
    private static final Set<String> STOPWORDS = Set.of(
            "创始人", "兼", "总部", "位于", "专注于", "获得", "领投", "亿元", "轮", "融资", "担任",
            "首席", "技术官", "曾任职", "知名", "风险投资", "发布", "新一代", "达成", "战略合作", "是",
            "的", "了", "和", "与", "及", "在", "向", "为", "将", "被", "由", "也", "并", "而",
            "其", "该", "此", "这", "那", "一", "两", "多", "个", "家", "名", "位", "款", "种",
            "等", "目前", "已经", "正在", "可以", "通过", "基于", "包括", "其中", "此外", "因此",
            "然而", "但是", "并且", "而且", "由于", "对于", "关于", "方面", "领域", "能力", "系统",
            "平台", "服务", "方案", "模型", "数据", "用户", "团队", "项目", "市场", "业务", "技术",
            "人工智能", "芯片", "研发"
    );

    private static final Set<String> SURNAMES = Set.of(
            "李", "王", "张", "刘", "陈", "杨", "黄", "赵", "周", "吴", "徐", "孙", "马", "朱", "胡",
            "林", "郭", "何", "高", "罗", "郑", "梁", "谢", "宋", "唐", "许", "韩", "冯", "邓", "曹",
            "彭", "曾", "肖", "田", "董", "袁", "潘", "于", "蒋", "蔡", "余", "杜", "叶", "程", "苏",
            "魏", "吕", "丁", "任", "沈", "姚", "卢", "傅", "钟", "姜", "崔", "谭", "廖", "范", "汪",
            "陆", "金", "石", "郝", "孔", "白", "康", "毛", "邱", "秦", "江", "史", "顾", "侯", "邵",
            "孟", "龙", "万", "段", "雷", "钱", "汤", "尹", "黎", "易", "常", "武", "乔", "贺", "赖",
            "龚", "文", "庞", "樊", "兰", "殷", "施", "陶", "洪", "安", "颜", "倪", "严", "牛", "温",
            "芦", "季", "俞", "章", "鲁", "葛", "伍", "韦", "申", "尤", "毕", "聂", "焦", "向", "柳",
            "邢", "路", "岳", "齐", "梅", "莫", "庄", "辛", "管", "祝", "左", "涂", "谷", "祁", "时",
            "舒", "耿", "牟", "卜", "詹", "关", "苗", "凌", "费", "纪", "靳", "盛", "童", "欧", "甄",
            "项", "曲", "成", "游", "阳", "裴", "席", "卫", "查", "屈", "鲍", "覃", "霍", "翁", "隋",
            "甘", "景", "薄", "单", "包", "司", "柏", "宁", "柯", "阮", "桂", "闵"
    );

    private static final Set<String> CITIES = Set.of(
            "北京", "上海", "广州", "深圳", "杭州", "成都", "武汉", "南京", "西安", "重庆", "天津",
            "苏州", "香港", "台北", "青岛", "大连", "厦门", "长沙", "郑州", "济南", "合肥", "福州",
            "昆明", "哈尔滨", "沈阳", "长春", "石家庄", "太原", "南昌", "贵阳", "南宁", "兰州",
            "海口", "银川", "西宁", "乌鲁木齐", "拉萨", "呼和浩特", "无锡", "宁波", "东莞", "佛山",
            "珠海", "中山", "常州", "嘉兴", "南通", "徐州", "温州", "金华", "泉州", "漳州", "烟台",
            "潍坊", "洛阳", "襄阳", "株洲", "惠州", "绍兴", "台州", "扬州", "盐城", "泰州", "镇江",
            "芜湖", "赣州", "九江", "绵阳", "廊坊", "保定", "唐山"
    );

    private static final Set<String> KNOWN_ORG = Set.of(
            "华为", "腾讯", "腾讯云", "阿里巴巴", "阿里", "字节跳动", "字节", "百度", "京东", "美团",
            "小米", "网易", "新浪", "搜狐", "快手", "滴滴", "拼多多", "蚂蚁集团", "蚂蚁", "京东云",
            "阿里云", "百度云", "红杉资本", "星辰科技", "苹果", "谷歌", "微软", "亚马逊", "Meta",
            "英伟达", "OpenAI", "特斯拉"
    );

    public GraphServiceImpl(Neo4jRestClient neo4j, LlmGraphExtractor llm,
                            DocumentChunkReadMapper chunkMapper, DocumentReadMapper docMapper) {
        this.neo4j = neo4j;
        this.llm = llm;
        this.chunkMapper = chunkMapper;
        this.docMapper = docMapper;
    }

    // ===================== 通用写（无文档维度，规则/文本模式） =====================

    @Override
    public void upsertEntities(List<EntityNode> entities) {
        for (EntityNode e : entities) {
            Map<String, Object> props = e.properties() == null ? Map.of() : e.properties();
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("name", e.name());
            params.put("gid", e.groupId());
            params.put("type", e.type() == null ? "概念" : e.type());
            params.put("props", props);
            neo4j.executeVoid(
                    "MERGE (n:Entity {name:$name, groupId:$gid}) "
                            + "SET n.type = $type, n.groupId = $gid, n += $props",
                    params);
        }
    }

    @Override
    public void upsertRelations(List<Relation> relations) {
        for (Relation r : relations) {
            Map<String, Object> props = r.properties() == null ? Map.of() : r.properties();
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("s", r.source());
            params.put("t", r.target());
            params.put("gid", r.groupId());
            params.put("type", r.type() == null ? "RELATED_TO" : r.type());
            params.put("props", props);
            neo4j.executeVoid(
                    "MATCH (a:Entity {name:$s, groupId:$gid}), (b:Entity {name:$t, groupId:$gid}) "
                            + "MERGE (a)-[r:REL {type:$type}]->(b) "
                            + "SET r.groupId = $gid, r += $props",
                    params);
        }
    }

    // ===================== 查（分组级，兼容旧数据） =====================

    @Override
    public GraphData query(String groupId, int limit) {
        List<GraphData.GraphNode> nodes = new ArrayList<>();
        List<GraphData.GraphLink> links = new ArrayList<>();

        List<List<Object>> nodeRows = neo4j.execute(
                "MATCH (n:Entity {groupId:$gid}) RETURN n.name, n.type, n.groupId LIMIT $limit",
                Map.of("gid", groupId, "limit", limit));
        for (List<Object> row : nodeRows) {
            nodes.add(new GraphData.GraphNode(str(row.get(0)), str(row.get(0)), str(row.get(1)), str(row.get(2)), null, null));
        }

        List<List<Object>> linkRows = neo4j.execute(
                "MATCH (a:Entity)-[r:REL]->(b:Entity) WHERE a.groupId=$gid "
                        + "RETURN a.name, b.name, r.type",
                Map.of("gid", groupId));
        for (List<Object> row : linkRows) {
            links.add(new GraphData.GraphLink(str(row.get(0)), str(row.get(1)), str(row.get(2))));
        }
        return new GraphData(nodes, links);
    }

    @Override
    public GraphStats stats(String groupId) {
        long nodeCount = 0;
        long relationCount = 0;
        Map<String, Long> nodeTypes = new LinkedHashMap<>();
        Map<String, Long> relationTypes = new LinkedHashMap<>();

        List<List<Object>> nc = neo4j.execute(
                "MATCH (n:Entity {groupId:$gid}) RETURN count(n)", Map.of("gid", groupId));
        if (!nc.isEmpty() && nc.get(0).get(0) != null) {
            nodeCount = ((Number) nc.get(0).get(0)).longValue();
        }
        List<List<Object>> rc = neo4j.execute(
                "MATCH (a:Entity)-[r:REL]->(b:Entity) WHERE a.groupId=$gid RETURN count(r)",
                Map.of("gid", groupId));
        if (!rc.isEmpty() && rc.get(0).get(0) != null) {
            relationCount = ((Number) rc.get(0).get(0)).longValue();
        }
        List<List<Object>> nt = neo4j.execute(
                "MATCH (n:Entity {groupId:$gid}) RETURN n.type, count(*) ORDER BY count(*) DESC",
                Map.of("gid", groupId));
        for (List<Object> row : nt) {
            nodeTypes.put(str(row.get(0)), ((Number) row.get(1)).longValue());
        }
        List<List<Object>> rt = neo4j.execute(
                "MATCH (a:Entity)-[r:REL]->(b:Entity) WHERE a.groupId=$gid "
                        + "RETURN r.type, count(*) ORDER BY count(*) DESC",
                Map.of("gid", groupId));
        for (List<Object> row : rt) {
            relationTypes.put(str(row.get(0)), ((Number) row.get(1)).longValue());
        }
        return new GraphStats(nodeCount, relationCount, nodeTypes, relationTypes);
    }

    // ===================== 规则/文本抽取（保留，供手动粘贴文本） =====================

    @Override
    public GraphData extractAndBuild(ExtractRequest request) {
        String text = request.text() == null ? "" : request.text();
        String groupId = request.groupId() == null ? "default" : request.groupId();
        Map<String, String> hints = request.typeHints() == null ? Map.of() : request.typeHints();

        if (llm.available()) {
            try {
                LlmGraphExtractor.LlmResult result = llm.extract(text);
                storeLlmResult(result, groupId, null, null);
                return query(groupId, 200);
            } catch (Exception e) {
                log.warn("LLM 抽取失败，回退规则抽取: {}", e.getMessage());
            }
        }
        return extractByRule(text, groupId, hints);
    }

    private GraphData extractByRule(String text, String groupId, Map<String, String> hints) {
        List<EntityNode> entities = new ArrayList<>();
        List<Relation> relations = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        String[] sentences = text.split("[。！？!?\\n；;]+");
        for (String sentence : sentences) {
            Set<String> words = new LinkedHashSet<>();
            Matcher qm = QUOTED.matcher(sentence);
            while (qm.find()) {
                String q = qm.group(1).trim();
                if (!q.isEmpty()) words.add(q);
            }
            Matcher m = CN_WORD.matcher(sentence);
            while (m.find()) {
                String w = m.group().trim();
                if (w.length() >= 2 && !STOPWORDS.contains(w)) words.add(w);
            }
            List<String> list = new ArrayList<>(words);
            if (list.size() > 15) list = list.subList(0, 15);

            List<String> entityNames = new ArrayList<>();
            for (String w : list) {
                String type = inferType(w, hints);
                if (seen.add(w)) {
                    entities.add(new EntityNode(w, type, groupId, Map.of()));
                }
                entityNames.add(w);
            }
            if (entityNames.size() >= 2) {
                String core = entityNames.get(0);
                for (int i = 1; i < entityNames.size(); i++) {
                    relations.add(new Relation(core, entityNames.get(i), "RELATED_TO", groupId, Map.of()));
                }
            }
        }
        upsertEntities(entities);
        upsertRelations(relations);
        return query(groupId, 200);
    }

    // ===================== 文档图谱（核心） =====================

    @Override
    public GraphData extractDocument(Long docId, Long groupId) {
        DocumentEntity doc = docMapper.selectById(docId);
        if (doc == null) {
            throw new IllegalArgumentException("文档不存在: " + docId);
        }
        Long gid = doc.getGroupId() != null ? doc.getGroupId() : groupId;
        String fileName = doc.getFileName();
        String gidStr = String.valueOf(gid);

        // 1) 先清掉该文档旧图
        clearDocument(gidStr, docId);

        // 2) 拼接文档全文（同库 document_chunks，按 chunk_index 排序）
        List<DocumentChunkEntity> chunks = chunkMapper.selectList(
                new QueryWrapper<DocumentChunkEntity>()
                        .eq("document_id", docId)
                        .eq("group_id", gid)
                        .orderByAsc("chunk_index"));
        StringBuilder sb = new StringBuilder();
        for (DocumentChunkEntity c : chunks) {
            if (c.getChunkText() != null && !c.getChunkText().isBlank()) {
                sb.append(c.getChunkText()).append("\n");
            }
        }
        String fullText = sb.toString();
        if (fullText.length() > 8000) {
            fullText = fullText.substring(0, 8000); // LLM 上下文限制，超长截断
        }
        if (fullText.isBlank()) {
            return documentGraph(gid, docId);
        }

        // 3) LLM 抽取并落库（以 documentId/fileName 隔离）
        try {
            LlmGraphExtractor.LlmResult result = llm.extract(fullText);
            storeLlmResult(result, gidStr, docId, fileName);
        } catch (Exception e) {
            log.error("文档 {} 图谱 LLM 抽取失败: {}", docId, e.getMessage());
            throw new IllegalStateException("文档图谱生成失败: " + e.getMessage(), e);
        }
        return documentGraph(gid, docId);
    }

    @Override
    public GraphData documentGraph(Long groupId, Long docId) {
        String gid = String.valueOf(groupId);
        List<GraphData.GraphNode> nodes = new ArrayList<>();
        List<GraphData.GraphLink> links = new ArrayList<>();

        List<List<Object>> nodeRows = neo4j.execute(
                "MATCH (n:Entity {groupId:$gid, documentId:$docId}) "
                        + "RETURN n.name, n.type, n.documentId, n.fileName LIMIT 500",
                Map.of("gid", gid, "docId", docId));
        for (List<Object> row : nodeRows) {
            Long did = row.get(2) instanceof Number ? ((Number) row.get(2)).longValue() : null;
            nodes.add(new GraphData.GraphNode(str(row.get(0)), str(row.get(0)), str(row.get(1)), gid, did, str(row.get(3))));
        }

        List<List<Object>> linkRows = neo4j.execute(
                "MATCH (a:Entity)-[r:REL]->(b:Entity) "
                        + "WHERE a.groupId=$gid AND a.documentId=$docId "
                        + "RETURN a.name, b.name, r.type",
                Map.of("gid", gid, "docId", docId));
        for (List<Object> row : linkRows) {
            links.add(new GraphData.GraphLink(str(row.get(0)), str(row.get(1)), str(row.get(2))));
        }
        return new GraphData(nodes, links);
    }

    @Override
    public List<DocGraphInfo> listDocuments(Long groupId) {
        String gid = String.valueOf(groupId);
        // 1) 该协作小组下所有「处理完成」且未删除的文档（来自 documents 表，含尚未生成图谱的老文档）
        List<DocumentEntity> docs = docMapper.selectList(
                new QueryWrapper<DocumentEntity>()
                        .eq("group_id", groupId)
                        .eq("status", "READY")
                        .and(w -> w.eq("deleted", false).or().isNull("deleted"))
                        .orderByDesc("id"));
        if (docs.isEmpty()) {
            return new ArrayList<>();
        }
        // 2) 一次性查出 Neo4j 中该小组已生成图谱的 documentId 及其节点数
        Set<Long> generatedIds = new HashSet<>();
        Map<Long, Long> nodeCntMap = new HashMap<>();
        List<List<Object>> rows = neo4j.execute(
                "MATCH (n:Entity {groupId:$gid}) WHERE n.documentId IS NOT NULL "
                        + "RETURN n.documentId, count(n) AS cnt",
                Map.of("gid", gid));
        for (List<Object> row : rows) {
            Long did = row.get(0) instanceof Number ? ((Number) row.get(0)).longValue() : null;
            long cnt = row.get(1) instanceof Number ? ((Number) row.get(1)).longValue() : 0;
            if (did != null) {
                generatedIds.add(did);
                nodeCntMap.put(did, cnt);
            }
        }
        // 3) 组装：包含未生成的老文档，未生成者 nodeCount=0，前端据此显示「生成图谱」入口
        List<DocGraphInfo> result = new ArrayList<>();
        for (DocumentEntity d : docs) {
            Long did = d.getId();
            long cnt = generatedIds.contains(did) ? nodeCntMap.getOrDefault(did, 0L) : 0L;
            result.add(new DocGraphInfo(did, d.getFileName(), cnt));
        }
        return result;
    }

    @Override
    public List<GroupInfo> groups() {
        List<GroupInfo> result = new ArrayList<>();
        List<List<Object>> rows = neo4j.execute(
                "MATCH (n:Entity) RETURN n.groupId AS gid, count(n) AS cnt ORDER BY cnt DESC",
                Map.of());
        for (List<Object> row : rows) {
            String gid = str(row.get(0));
            long cnt = row.get(1) instanceof Number ? ((Number) row.get(1)).longValue() : 0;
            if (gid != null && !gid.isBlank()) {
                result.add(new GroupInfo(gid, cnt));
            }
        }
        return result;
    }

    @Override
    public void clear(String groupId) {
        neo4j.executeVoid(
                "MATCH (a:Entity)-[r:REL]->(b:Entity) WHERE a.groupId=$gid DELETE r",
                Map.of("gid", groupId));
        neo4j.executeVoid(
                "MATCH (n:Entity {groupId:$gid}) DELETE n",
                Map.of("gid", groupId));
    }

    /** 清除某文档的旧图谱（重新生成前调用） */
    private void clearDocument(String gid, Long docId) {
        neo4j.executeVoid(
                "MATCH (a:Entity)-[r:REL]->(b:Entity) WHERE a.groupId=$gid AND a.documentId=$docId DELETE r",
                Map.of("gid", gid, "docId", docId));
        neo4j.executeVoid(
                "MATCH (n:Entity {groupId:$gid, documentId:$docId}) DELETE n",
                Map.of("gid", gid, "docId", docId));
    }

    // ===================== 内部工具 =====================

    /** 把 LLM 抽取结果落库；docId/fileName 为 null 时按分组级汇总存储 */
    private void storeLlmResult(LlmGraphExtractor.LlmResult result, String groupId,
                                 Long docId, String fileName) {
        Set<String> names = new LinkedHashSet<>();
        Map<String, String> typeMap = new HashMap<>();
        for (LlmGraphExtractor.LlmEntity e : result.entities) {
            if (e.name != null && !e.name.isBlank()) {
                names.add(e.name);
                typeMap.put(e.name, normalizeType(e.type));
            }
        }
        for (LlmGraphExtractor.LlmRelation r : result.relations) {
            if (r.source != null) names.add(r.source);
            if (r.target != null) names.add(r.target);
        }
        for (String n : names) {
            String type = typeMap.getOrDefault(n, "概念");
            if (docId == null) {
                upsertEntities(List.of(new EntityNode(n, type, groupId, Map.of())));
            } else {
                upsertDocEntity(n, type, groupId, docId, fileName);
            }
        }
        for (LlmGraphExtractor.LlmRelation r : result.relations) {
            if (r.source == null || r.target == null || r.source.isBlank() || r.target.isBlank()) continue;
            if (!names.contains(r.source) || !names.contains(r.target)) continue;
            String relType = (r.type == null || r.type.isBlank()) ? "RELATED_TO" : r.type;
            if (docId == null) {
                upsertRelations(List.of(new Relation(r.source, r.target, relType, groupId, Map.of())));
            } else {
                upsertDocRelation(r.source, r.target, relType, groupId, docId, fileName);
            }
        }
    }

    private void upsertDocEntity(String name, String type, String groupId, Long docId, String fileName) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", name);
        params.put("gid", groupId);
        params.put("docId", docId);
        params.put("type", type);
        params.put("fileName", fileName == null ? "" : fileName);
        neo4j.executeVoid(
                "MERGE (n:Entity {name:$name, groupId:$gid, documentId:$docId}) "
                        + "SET n.type=$type, n.groupId=$gid, n.documentId=$docId, n.fileName=$fileName",
                params);
    }

    private void upsertDocRelation(String src, String tgt, String relType, String groupId, Long docId, String fileName) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("s", src);
        params.put("t", tgt);
        params.put("gid", groupId);
        params.put("docId", docId);
        params.put("type", relType);
        params.put("fileName", fileName == null ? "" : fileName);
        neo4j.executeVoid(
                "MATCH (a:Entity {name:$s, groupId:$gid, documentId:$docId}), "
                        + "(b:Entity {name:$t, groupId:$gid, documentId:$docId}) "
                        + "MERGE (a)-[r:REL {type:$type}]->(b) "
                        + "SET r.groupId=$gid, r.documentId=$docId, r.fileName=$fileName",
                params);
    }

    private String inferType(String word, Map<String, String> hints) {
        for (Map.Entry<String, String> e : hints.entrySet()) {
            if (word.contains(e.getKey())) return e.getValue();
        }
        if (KNOWN_ORG.contains(word)) return "机构";
        if (CITIES.contains(word) || word.endsWith("省") || word.endsWith("市")
                || word.endsWith("区") || word.endsWith("县") || word.endsWith("岛")) {
            return "地点";
        }
        if (word.endsWith("公司") || word.endsWith("集团") || word.endsWith("银行")
                || word.endsWith("大学") || word.endsWith("学院") || word.endsWith("医院")
                || word.endsWith("科技") || word.endsWith("股份") || word.endsWith("有限公司")
                || word.endsWith("企业") || word.endsWith("资本") || word.endsWith("投资")
                || word.endsWith("所") || word.endsWith("院") || word.endsWith("协会")
                || word.endsWith("基金会") || word.endsWith("局") || word.endsWith("厅")
                || word.endsWith("部") || word.endsWith("云")) {
            return "机构";
        }
        if (word.endsWith("一号") || word.endsWith("版") || word.endsWith("Pro")
                || word.endsWith("Max") || word.endsWith("系列") || word.endsWith("App")
                || word.endsWith("APP")) {
            return "产品";
        }
        if (word.length() >= 2 && word.length() <= 3 && SURNAMES.contains(word.substring(0, 1))) {
            return "人物";
        }
        return "概念";
    }

    private String normalizeType(String t) {
        if (t == null || t.isBlank()) return "概念";
        String s = t.trim();
        if (s.contains("人")) return "人物";
        if (s.contains("机构") || s.contains("公司") || s.contains("企业") || s.contains("组织")) return "机构";
        if (s.contains("地点") || s.contains("城市") || s.contains("地")) return "地点";
        if (s.contains("产品") || s.contains("品")) return "产品";
        if (s.contains("事件")) return "事件";
        if (s.contains("时间") || s.contains("日期")) return "时间";
        return "概念";
    }

    private String str(Object o) {
        return o == null ? "" : o.toString();
    }
}
