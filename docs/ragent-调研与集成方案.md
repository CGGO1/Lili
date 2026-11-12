# ragent 项目调研与 Lili / Argus 集成方案

> 调研对象：<https://github.com/nageoffer/ragent>（Apache-2.0，企业级 Agentic RAG 智能体，Java + Spring Boot 4 + React）
> 集成目标：`E:\ai_knowledge-base\Lili-backend`（Argus 的 fork，Spring Boot 3.5 / Java 21 微服务）
> 调研日期：2026-08-21

---

## 1. ragent 是什么

nageoffer/ragent 是一个**全链路、工程化的 Agentic RAG 平台**，从文档入库到智能问答完整覆盖，明确以"后端程序员转型 AI 工程师"为教学定位。代码规模约 6.1 万行 Java 主代码，前端 2.75 万行 TSX，22 张业务表，84 个测试点。

后端按职责分为 7 个 Maven 模块：

| 模块 | 职责 |
|------|------|
| `framework` | 统一响应/异常、认证上下文、幂等、分布式 ID、MQ 适配、Trace、SSE 与跨节点流式取消 |
| `infra-ai` | Chat / Embedding / Rerank / VLM 客户端、模型档位、路由、首包探测、健康与降级 |
| `system` | 用户认证与审计日志 |
| `rag` | RAG 问答、知识库、入库 Pipeline、意图树、检索、会话及管理端 API |
| `agent` | Agent 执行架构（v2 ReAct），RAG 管线作为工具接入 |
| `bootstrap` | 启动装配层 |
| `mcp-server` | 基于 MCP Java SDK 的独立工具服务（天气/票务/销售/联网搜索示例） |

核心能力：混合检索（向量 + ES 关键词 + LightRAG 图谱 + 联网搜索）、查询词映射/问题重写/拆分、树形意图识别与多知识库路由、会话记忆（最近 N 轮 + 持久化摘要）、MCP 工具、流量保护（Redis 公平排队 + 分布式并发）、模型三态熔断降级、可编排入库 Pipeline、回答溯源/反馈/Trace、管理后台（KPI 仪表盘）。

---

## 2. 能力对照：ragent vs Lili 现状

| 能力 | ragent | Lili 现状 | 结论 |
|------|--------|-----------|------|
| 混合检索（Milvus+ES+RRF+rerank） | ✅ | ✅ `lili-retrieval-service` 已实现 | **已覆盖** |
| 结构感知分块（Block 级：标题/段落/表格/列表/代码/图片） | ✅ 基于结构化 Block 模型 | ⚠️ `StructureAwareChunkTransformer` 仅按标题/段落/句子递归切，会**切断表格/代码/列表** | **可提升** |
| 章节路径注入向量文本（outline context） | ✅ `embeddingText = 章节路径 + 正文` | ⚠️ `sectionPath` 仅存元数据，未进入嵌入文本 | **可提升** |
| 文档解析（PDF/Word/PPT/网页/Excel） | ✅ MinerU + VLM + 多解析器 | ✅ `lili-engine` 已有 PDFBox/POI/本地文件存储解析链 | **已覆盖** |
| Agent / ReAct 执行 | ✅ v2 ReAct | ✅ `lili-qa-service` 已有 assistant/agent + memory + tool + OCR | **已覆盖** |
| 查询重写 / 问题拆分 / 意图树路由 | ✅ | ⚠️ 检索侧有 RRF+rerank，但缺显式 query rewrite 与意图树 | **可提升（二期）** |
| 模型三态熔断降级 | ✅ `infra-ai` | ❌ `lili-engine` LLM 客户端未见熔断 | **可提升（二期）** |
| 流量保护（Redis 公平排队 + 并发控制） | ✅ | ⚠️ `lili-gateway` 有基础限流，无公平排队 | **可提升（二期）** |
| MCP Server（Java SDK） | ✅ | ⚠️ Lili 有自有 tool 体系，非标准 MCP | 视需（二期） |
| 管理后台 KPI 仪表盘 | ✅ | ❌ Lili 暂无 | 视需（二期） |
| 入库 Pipeline 编排（节点/条件/链式/远程刷新/事务消息） | ✅ | ⚠️ Lili 有 transformer 链，偏弱编排 | 可提升（二期） |

**关键判断**：Lili 已经是一个非常成熟的 RAG 微服务系统，ragent 中"混合检索""Agent/ReAct""文档解析"等重头能力 Lili 都已具备，**不应重复造轮子**。真正有增量价值、且能低风险落地的是：

1. **【一期·已集成】块级结构感知分块（Block-aware Chunking）**
   - 让表格、代码块、列表作为**不可分割的原子块**，不再被切断；
   - 将**章节路径（outline）注入向量文本**，提升检索时的层级语义召回。
   - 这两点直接改善检索质量，对贵司的服装工艺单、BOM 表、规格书等**表格/代码密集文档**收益最大。
2. **【二期·建议】查询重写 + 意图树路由**：提升多轮口语化 query 的召回。
3. **【二期·建议】模型三态熔断降级**：增强 LLM 调用韧性。
4. **【二期·建议】Redis 公平排队流量保护**：高并发问答场景的公平性。

---

## 3. 一期集成内容（已落地代码）

新增 `lili-ingestion-service` 中的块级分块实现，作为 `StructureAwareChunkTransformer` 的可切换替代：

- `Block.java` —— 抽取出的语义块模型（类型：标题/段落/表格/代码/列表）。
- `BlockExtractor.java` —— 从清洗后的纯文本中识别原子块（尊重代码围栏、Markdown 表格、列表、启发式标题）。
- `BlockAwareChunkTransformer.java` —— 实现 `DocumentTransformer`：按 token 预算把块贪心打包成切片，**表格/代码/列表原子保留**，并把当前章节路径前缀注入切片文本（进入嵌入）。
- `ChunkingProperties.java` —— 新增开关：`strategy`（structure-aware / block-aware）、`prependOutline`、`atomicTables`、`atomicCode`、`atomicLists`、`detectHeadings`。
- `DocumentIngestionConfiguration.java` + `EtlDocumentIngestionProcessor.java` —— 按 `strategy` 选择分块器，默认仍为 `structure-aware`（**不改变现有行为**）。

### 激活方式
在 `lili-ingestion-service` 的 `application.yml` 中设置（枚举值用常量名，避免绑定歧义）：
```yaml
ingestion:
  chunking:
    strategy: BLOCK_AWARE      # 默认 STRUCTURE_AWARE，切换为块级分块
    prepend-outline: true      # 将章节路径注入向量文本
    atomic-tables: true
    atomic-code: true
    atomic-lists: true
    detect-headings: true
```

### 已知限制（重要）
- Lili 的 `MdDocumentParser` 在解析阶段会**剥离 Markdown 的 `#`、代码围栏**等结构标记（PDF/DOCX 解析保留代码围栏），因此块抽取器对 MD 文件的"标题层级"依赖**启发式识别**（短行、编号、全大写等），可能漏判或误判；PDF/DOCX 的表格/代码识别更可靠。
- 若要获得 ragent 级别的精确结构（标题层级、图片块），需进一步改造解析器使其输出**结构化 Block**（类似 ragent 的 `parser/model/Block`），这属于二期深度集成，涉及 `lili-engine` 解析链重构。

---

## 4. 二期候选（未实现，供决策）

| 项目 | 价值 | 工作量 | 风险 |
|------|------|--------|------|
| 查询重写 + 意图树路由 | 高 | 中 | 低（接入现有 LLM） |
| 模型三态熔断降级 | 中 | 中 | 低 |
| Redis 公平排队 | 中 | 中 | 中（需 Redis Lua） |
| 解析器结构化 Block 输出 | 高 | 高 | 中（改动解析链） |
| MCP Server 接入 | 中 | 中 | 低 |
| 管理后台 KPI 仪表盘 | 低 | 高 | 低 |

---

## 5. 结论

ragent 是一个优秀的工程化参考，但 Lili/Argus 已具备其大部分核心能力。**一期集成的核心增量是"块级结构感知分块 + 章节路径注入向量文本"**，已以可切换、不改变默认行为的方式落地，建议在下次文档重新入库（或增量入库）时验证检索召回质量。

## 6. 二期进展（2026-08-21 续）

**关键再发现**：深入 `lili-retrieval-service` 后确认，Lili **已经实现**了一期报告里列为"二期首选"的"查询重写 + 意图树路由"能力：

- `QuestionQueryRewriteService`：规则式查询重写（去客套词、按标点拆分子句）。
- `QueryPlanningService` + `QueryPlanStrategy`（DIRECT / REWRITE / DECOMPOSE / GLOBAL）：**LLM 查询规划**，已接入专用 `queryPlanningChatClient`。
- `DomainSynonymExpander`：服装外贸领域同义词扩展。
- `HybridChunkRetrievalService`：向量 + ES 关键词双通道、RRF 融合、聚类分组、邻居窗口扩展、rerank（bge-reranker-v2-m3，失败自动降级）、`EvidenceLevel` 证据等级评估、Redis 检索缓存。

因此**不应重复造轮子**，二期转向 ragent 中 Lili 真正缺失的高价值项。

### 6.1 本期已落地：rerank 证据相关性闸门（minRerankScore）

- 文件：`lili-retrieval-service/.../rag/HybridChunkRetrievalService.java`
- 改动：rerank 实际生效后，按配置阈值 `lili.rag.retrieval.min-rerank-score`（默认 `-1.0` 关闭）丢弃 rerank 分数低于阈值的候选块；闸门关闭时**完全保持现有行为**。
- 价值：ragent 的"证据相关性闸门"思路——低相关性块直接不进入上下文，提升回答可信度、降低幻觉。
- 启用示例（`application.yml`）：
  ```yaml
  lili:
    rag:
      retrieval:
        min-rerank-score: 0.1   # <=0 关闭；建议 0.05~0.15 起步，按业务验证调
  ```

### 6.2 仍待做的 ragent 特性（按推荐顺序）

| 项目 | 价值 | 工作量 | 风险 | 状态 |
|------|------|--------|------|------|
| 查询重写 + 意图树路由 | 高 | — | — | **Lili 已具备**（规则重写 + LLM 规划 + 同义词） |
| rerank 证据相关性闸门 | 高 | 低 | 低 | **✅ 已落地（本期）** |
| 模型三态熔断降级（infra-ai） | 中 | 中 | 中 | 待做 |
| Redis 公平排队流量保护 | 中 | 中 | 中 | 待做 |
| 解析器结构化 Block 输出 | 高 | 高 | 中 | 待做（一期块级分块的深化） |
| MCP Server（Java SDK） | 中 | 中 | 低 | 待做 |
| 管理后台 KPI 仪表盘 | 低 | 高 | 低 | 待做 |

**下一步建议**：优先做"模型三态熔断降级"（增强 LLM 调用韧性，与 Lili 现有 `QueryPlanningService` 的失败回退互补）或"Redis 公平排队"（高并发问答公平性）。两处均为生产级加固，建议其一继续。

---

## 7. 文档预览能力调研与 DOCX 预览修复（2026-08-21 续）

### 7.1 ragent 的文档预览是怎么做的

ragent 前端（React/TS）采用**后端只出二进制、前端按格式各显神通**的架构：

- 后端只提供一个**带鉴权的二进制下载端点**（原始文件流），不做任何"预览转换"。
- 前端拿到 Blob 后按扩展名分流到不同渲染器，且**重依赖一律 `React.lazy` 按需加载**，不拖累首屏：
  - **PDF** → `pdf.js`，canvas 渲染 + `IntersectionObserver` 懒加载分页。
  - **DOCX** → `docx-preview`，**把 .docx 二进制在浏览器里直接渲染成真实 HTML**（保留标题层级、表格、样式、分页），不是纯文本。
  - **XLSX/CSV** → `x-data-spreadsheet` / `exceljs` 表格渲染。
  - **图片** → 原生 `<img>`。
  - **MD / TXT** → Markdown 渲染。
- 核心思路：**预览不走"后端文本解析 → 前端再 Markdown"的链路**，而是尽量在客户端还原原文档的真实排版。

### 7.2 Lili 预览的痛点

Lili 后端同样已有 `GET /api/documents/{id}/download`（原始字节）与 `GET /api/documents/{id}/preview`（解析纯文本）。
前端 `DocumentPreviewModal.vue` 此前对 PDF(iframe)、图片(二进制)、XLSX(SheetJS)、代码(高亮) 渲染都不错，
**唯独 DOCX 走的是 `/preview` 纯文本 → 当 Markdown 渲染**，丢失了所有真实排版（表格变纯文本、样式全无），
这正是用户反馈的"文件预览不太行"。

### 7.3 已落地：全格式预览借鉴 ragent（2026-08-21 续·二期）

把 `DocumentPreviewModal.vue` **整体重写**，按扩展名分流到与 ragent 一致的客户端渲染器，重依赖一律动态 `import` 按需加载（Vue 等价 ragent 的 `React.lazy`）：

| 格式 | 渲染方案（借鉴 ragent） | 新增文件 / 依赖 |
|------|--------------------------|------------------|
| **PDF** | `pdfjs-dist` v4.10.38，canvas 逐页渲染；`IntersectionObserver` 视口内才渲染、`ResizeObserver` 跟随容器宽度；`MAX_PIXEL_RATIO=2`、`PRERENDER_MARGIN=600px`；worker 经 `new URL('pdfjs-dist/build/pdf.worker.min.mjs', import.meta.url)` 走构建产物（不依赖 CDN） | `PdfPage.vue`（新）、`pdfLoader.ts`（新）、`pdfjs-dist: ^4.10.38` |
| **DOCX** | `docx-preview` `^0.4.0` 把 .docx 二进制在浏览器渲染为真实 HTML（保留表格/样式/分页/页眉页脚/脚注），选项与 ragent 完全一致：`{inWrapper:true, breakPages:true, ignoreWidth:true, ignoreHeight:true, renderHeaders:true, renderFooters:true, renderFootnotes:true, renderEndnotes:true, useBase64URL:true}`；失败回退后端纯文本 | `docx-preview: ^0.4.0` |
| **XLSX/XLS** | `@js-preview/excel` `^1.7.14`（内部 exceljs + x-data-spreadsheet）渲染真表格（多 sheet / 合并单元格 / 单元格样式）；失败回退既有 SheetJS HTML 表格 | `@js-preview/excel: ^1.7.14` |
| **CSV/TSV** | `csvToMarkdown.ts`（新）转为 Markdown 表格渲染，而非裸文本 | `csvToMarkdown.ts`（新） |
| **图片**（png/jpg/jpeg/gif/bmp/webp/**svg**） | 直接取原始二进制 Blob 用原生 `<img>` 展示，绕过后端文本解析 | — |
| **MD/Markdown/DOC/TXT** | 后端纯文本 → Markdown 渲染（`.doc` 走 `DocDocumentParser` 文本） | — |
| **PPTX/PPT** | 后端文本 → 幻灯片卡片（Lili 既有能力；ragent 不预览 PPT，保留） | — |
| **其他**（代码/配置等） | `highlight.js` 语法高亮 | — |

> 核心思路与 ragent 一致：**预览不走"后端文本解析 → 前端再 Markdown"的链路**，而是尽量在客户端还原原文档真实排版；重依赖均按需加载不拖累首屏。

### 7.4 上传文件格式白名单对齐 ragent（2026-08-21 续·二期）

ragent 的上传 `accept` 白名单（原文）：`.pdf,.md,.markdown,.doc,.docx,.txt,.xlsx,.xls,.csv,.png,.jpg,.jpeg,.svg`（**不含** pptx / tsv / 代码 / 配置）。

Lili 原有白名单本就是 ragent 的**超集**（已含 tsv / 代码 / 配置 / pptx 等），唯一缺口是 **`.doc`（旧版 Word）与 `.svg`（矢量图）**。本期补齐：

- **前端** `UploadDialog.vue`：`allowedExts` 与 `<input accept>` 增加 `.doc`、`.svg`，提示文案补充 CSV·SVG。
- **后端** `DocumentUploadService.SUPPORTED_EXTENSIONS`：增加 `"doc"`、`"svg"`（与 `DocumentParserFactory` 保持一致）。
  - `.doc`：后端 `DocDocumentParser`（POI HWPF）**原本就支持**，仅白名单漏配，补上即可上传+入库。
  - `.svg`：前端按图片预览（`<img>`），后端无对应文本解析器——为避免"上传后入库失败"，将其注册为**纯文本入库**（与 xml/html 同策略，复用 `TxtDocumentParser`），并在 `DocumentParserFactory.SUPPORTED_EXTENSIONS` 增加 `"svg"`。
- **刻意未加**（png/jpg/jpeg）：ragent 列表里的点阵图在本知识库（文本 RAG）无对应文本解析器，纳入白名单会导致上传后入库失败，故不纳入。前端 `accept` 也只加了 `.svg` 未加点阵图，前后端保持一致。

### 7.5 启用与验证（需用户本地执行）

前端改动**未在沙箱编译**，请在本机执行：

```bash
# 前端：拉取 3 个新依赖并构建
cd E:\ai_knowledge-base\Lili-frontend
npm install            # 拉取 docx-preview / pdfjs-dist / @js-preview/excel
npm run dev            # 或 npm run build

# 后端：编译改动（DocumentUploadService / DocumentParserFactory / TxtDocumentParser）
cd E:\ai_knowledge-base\Lili-backend
mvn -q -pl lili-knowledge-service,lili-engine -am compile
```

验证清单：
- **PDF**：大文件应分页懒加载、滚动流畅，不再用重 iframe。
- **DOCX**：含表格/多级标题/样式的 .docx 打开即见**带排版真实页面**（非纯文本）；异常时回退纯文本不崩溃。
- **XLSX/XLS**：多 sheet、合并单元格、单元格样式正常；exceljs 异常时回退 SheetJS。
- **CSV/TSV**：渲染为 Markdown 表格。
- **SVG**：上传后预览为图片；同时作为文本入库（检索可命中其中文字）。
- **.doc**：现在可上传并入库（此前白名单拒绝）。

### 7.6 仍可借鉴 ragent 的预览增强（待做）

- **PPTX 真实渲染**：当前 Lili 把 PPTX 当 Markdown 卡片展示，未来可接 `pdf.js` 转图 / `pptxgenjs` 真实渲染（ragent 也不预览 PPT，属可选增强）。
- **统一"按需加载"**：XLSX(`@js-preview/excel`)、代码高亮等也可进一步用动态 `import` 瘦身首屏（PDF/DOCX 已做到）。
- **PDF 工具栏**：ragent 的 PdfPreview 可补缩放/页码跳转，当前 Lili 仅基础滚动分页。



