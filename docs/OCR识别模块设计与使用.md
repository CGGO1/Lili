# OCR 识别模块（Lili 版）

> 状态：v2.0 已落地（后端 + 评测门禁 + 反馈闭环）
> 核心能力：**通用识别** —— 任意单据/文档/图片都能识别，输出 JSON 的 key 为中文、value 为字段值，结构按内容自由组织（不限定固定字段）
> 特性：通用识别（GENERAL）、LLM 二次裁判、评测门禁、纠错反馈闭环

---

## 1. 背景与目标

传统固定模板的 OCR（识别类型→预设字段/结构/提示词）存在几个痛点：

1. **固定模板不通用**：只能识别预设字段的单据，换一种单据（发票/装箱单/质检报告/合同…）就无法覆盖，新增字段要改配置；
2. **没有评测门禁**：改提示词、换模型没有回归测试，质量靠感觉；
3. **没有纠错反馈闭环**：人工改完错就结束，不会沉淀为示例/评测样本。

本模块在 Lili（ai_knowledge base）落地 **通用 OCR 识别**，补齐上述痛点：

- **通用识别（GENERAL，默认）**：不绑定字段池，模型按图片/文档实际内容自由提取，输出 key 为中文、value 为值的 JSON；发票、订单、装箱单、合同、质检报告、截图等都能识别；
- 目标是「什么都能识别、识别更准、可量化、可回归、越用越准」。

## 2. 架构

```text
POST /api/ocr/recognize（图片 data URL 或 /api/files/ 代理地址）
        │
        ▼
OcrRecognitionService（识别引擎）
  ├─ 配置解析：识别类型 → 输出结构(schema) → Prompt模板 → 字段池（GENERAL 字段池为空）
  ├─ Prompt 组装：前导语 + 任务描述 + JSON参考/模板 + few-shot + 输出红线
  │    └─ 通用模式（字段池为空）：让模型按内容自由组织中文 key 的 JSON
  ├─ 识别走原有视觉模型 GLM-4.6V-Flash（不引入新模型）
  ├─ 真实校验：JSON 合法性 + 非空（有字段池配置时再做必填/类型/枚举/日期校验）
  ├─ 综合评分：完整性40 + 格式规范性30 + 置信度30（及格60）
  ├─ 最优选择：高分优先，同分取低成本/低耗时
  ├─ LLM 二次裁判（Self-RAG）：视觉模型拿着图片逐字段核对提取结果
  └─ 落库 + 用量上报（复用 llm_usage_records，module=OCR）

反馈闭环：
  人工修正 → ocr_corrections（used_as_example=true）
    → 下次识别自动作为 few-shot 正确输出示例
    → 可导出为 ocr-eval 评测样本
```

## 3. 数据库表（PostgreSQL）

| 表 | 说明 |
| --- | --- |
| `ocr_recog_types` | 识别类型（GENERAL=通用识别，默认唯一启用类型） |
| `ocr_field_defs` | 可提取字段池（code 为程序引用键；通用类型不配置 = 通用模式） |
| `ocr_schemas` | 输出结构（JSON 参考示例） |
| `ocr_prompt_templates` | Prompt 模板（前导语 + 规则，多版本） |
| `ocr_tasks` | 识别任务（最优结果、评分、裁判明细、校验问题） |
| `ocr_task_results` | 各模型识别结果（评分、耗时、成本） |
| `ocr_corrections` | 人工纠错记录（反馈闭环） |

建表 + 种子数据（GENERAL 类型 + 默认结构 + 默认提示词）见
`docker/sql/ocr_order_recognition.sql`。全新数据库自动执行；已有库手动执行一次（幂等，可重复执行）。

## 4. API

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/ocr/recognize` | 图片/文件识别，返回最优结果 + 各模型评分 + 校验问题 + 裁判结果 |
| GET | `/api/ocr/types` | 识别类型列表（GENERAL 排最前，前端默认选中） |
| GET | `/api/ocr/tasks` | 我的识别任务（最近 50 条） |
| GET | `/api/ocr/tasks/{id}` | 任务详情（含各模型结果） |
| POST | `/api/ocr/corrections` | 人工纠错（反馈闭环） |

`/api/ocr/**` 经网关路由到 lili-qa-service，JWT 鉴权与现有接口一致。

### 4.1 识别请求示例

```json
{
  "recogTypeCode": "GENERAL",
  "images": ["data:image/png;base64,...."],
  "groupId": 1
}
```

### 4.2 识别响应结构

> 识别结果 `bestResult.data` 为 JSON 对象，**key 全部为中文，value 为字段值**。
> 通用识别下结构不固定，按图片内容自由组织；以下为发票示例：

```json
{
  "taskId": 1,
  "taskNo": "OCR1723000000000ABCD1234",
  "success": true,
  "qualityScore": 92,
  "confidence": 0.9,
  "judgePassed": true,
  "totalDurationMs": 8500,
  "bestResult": {
    "modelId": "glm-4.6v-flash",
    "modelName": "智谱GLM-4.6V-Flash（免费）",
    "data": {
      "单据类型": "发票",
      "单据编号": "INV-2026-0818",
      "开票日期": "2026-08-18",
      "买方": "SUNRISE TRADING CO., LTD",
      "卖方": "LILI (HONGKONG) GARMENT COMPANY LIMITED",
      "币种": "USD",
      "总金额": 8450,
      "明细": [
        { "品名": "KIDS T-SHIRT", "数量": 200, "单价": 12.5, "金额": 2500 },
        { "品名": "KIDS SHORTS", "数量": 300, "单价": 14, "金额": 4200 }
      ]
    },
    "qualityScore": 92,
    "passed": true,
    "issues": []
  },
  "allResults": [ { "modelId": "...", "qualityScore": 88, "passed": true } ]
}
```

## 5. 配置（application.yml）

`lili.ocr.*`（见 lili-qa-service 的 `application.yml`）：

- `models`：视觉模型列表。`glm-4.6v-flash` 默认启用（免费，走已有 `glmVisionChatModel`）；
  当前只配置原有 `glm-4.6v-flash`，不引入新模型。
- `judge`：二次裁判开关/阈值/权重。
- `few-shot`：纠错示例开关与数量。
- `executor`：并行线程池与超时。

生产环境同步到 Nacos 的 `lili-qa-service.yaml`。

## 6. 评测门禁（ocr-eval）

```bash
cd ocr-eval
python make_samples.py                 # 生成合成通用单据样本（发票/装箱单/质检报告，可替换为真实扫描件）
export OCR_TOKEN=<JWT>
python gate.py run                     # collect（调识别接口）+ judge（计算指标判定闸门）
```

指标与闸门阈值（`dataset.json` 的 `meta.gate` 可覆盖）：

| 指标 | 含义 | 闸门 |
| --- | --- | --- |
| `field_f1` | 字段级 F1（输出字段与标准答案匹配） | ≥ 0.9 |
| `value_accuracy` | 值准确率（字符串精确/数字近似） | ≥ 0.85 |

评测集 v2.0 覆盖三种通用单据（发票/装箱单/质检报告），expected 全部为中文 key，
验证「任意单据 → 中文 key JSON」的通用识别能力。

**改提示词、换模型、改字段结构后必须跑一遍**，低于阈值阻断发布。评测门禁是
本模块质量可持续的核心。

## 7. 反馈闭环

识别结果不理想 → 人工在页面/接口修正 → 调 `POST /api/ocr/corrections` 落库
→ 下次识别自动把最近 2 条纠错作为「正确输出示例」注入 Prompt（few-shot）
→ 定期把纠错数据导出补充进 `ocr-eval/dataset.json` 成为回归样本。

## 8. 能力清单

| 能力 | 说明 |
| --- | --- |
| 通用识别（任意单据 → 中文 key JSON） | ✅ GENERAL 类型，字段池为空即通用模式 |
| 配置中心（类型/字段/结构/提示词） | ✅ code 引用，无硬编码崩溃 |
| 多模型并行 + 评分选优 | ✅ 复用原有 GLM 视觉模型，代码保留扩展位 |
| 评测门禁/回归测试 | ✅ ocr-eval gate（多单据样本） |
| LLM 二次裁判（逐字段核对图片） | ✅ Self-RAG 式 |
| 纠错反馈闭环（few-shot 沉淀） | ✅ |
| 用量/计费/审计 | ✅ 复用 llm_usage_records |

## 9. 后续路线

1. 扩充通用评测样本（建议 30~50 条，覆盖发票/装箱单/合同/质检报告/运单/报关单及模糊扫描）；
2. 识别失败自动降级：低分结果自动触发第二次识别（换模型/换提示词）；
3. 裁判明细展示：每字段 present/correct/note 供人工快速定位；
4. 按单据类型沉淀 few-shot 示例（纠错数据按类型分组注入）；
5. 通用模式下可选「表格识别」增强（多行多列表格高保真提取）。
