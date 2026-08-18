-- ============================================================
-- OCR 识别模块（Lili 版）
-- ------------------------------------------------------------
-- 能力：通用识别（GENERAL）—— 任意单据/文档/图片 → 中文 key JSON
-- 特性：LLM 二次裁判、评测门禁、纠错反馈闭环。
--
-- 生效方式：
--   1) 全新数据库：放在 docker/sql/ 下，由 PostgreSQL
--      /docker-entrypoint-initdb.d 自动执行（按文件名顺序）；
--   2) 已有数据库：手动执行本文件（幂等，可重复执行）。
-- ============================================================

-- ------------------------------------------------------------
-- 识别类型（业务单据类型：通用 / 订单 / 装箱单 / 发票 / 质检报告…）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_recog_types (
    id                  BIGSERIAL       PRIMARY KEY,
    type_code           VARCHAR(64)     NOT NULL,
    type_name           VARCHAR(100)    NOT NULL,
    description         VARCHAR(500),
    default_schema_id   BIGINT,
    default_prompt_id   BIGINT,
    status              SMALLINT        NOT NULL DEFAULT 1,
    sort_order          INT             NOT NULL DEFAULT 0,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT uk_ocr_recog_type_code UNIQUE (type_code)
);

COMMENT ON TABLE  ocr_recog_types              IS 'OCR识别类型（业务单据类型）';
COMMENT ON COLUMN ocr_recog_types.type_code    IS '类型编码，如 GENERAL';
COMMENT ON COLUMN ocr_recog_types.type_name    IS '类型名称';
COMMENT ON COLUMN ocr_recog_types.default_schema_id IS '默认输出结构ID';
COMMENT ON COLUMN ocr_recog_types.default_prompt_id IS '默认Prompt模板ID';
COMMENT ON COLUMN ocr_recog_types.status       IS '0禁用 1启用';

-- ------------------------------------------------------------
-- 字段定义（可提取字段池，后端用 field_code 引用，不硬编码中文名；
-- 通用识别类型不配置字段池 → 后端走通用模式，结构由内容决定）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_field_defs (
    id                  BIGSERIAL       PRIMARY KEY,
    recog_type_id       BIGINT          NOT NULL,
    field_code          VARCHAR(64)     NOT NULL,
    field_name          VARCHAR(100)    NOT NULL,
    field_type          VARCHAR(20)     NOT NULL DEFAULT 'string',
    field_desc          VARCHAR(500),
    enum_values         TEXT,
    unit                VARCHAR(20),
    required            BOOLEAN         NOT NULL DEFAULT FALSE,
    parent_id           BIGINT,
    sort_order          INT             NOT NULL DEFAULT 0,
    system_locked       BOOLEAN         NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT uk_ocr_field_def_type_code UNIQUE (recog_type_id, field_code)
);

COMMENT ON TABLE  ocr_field_defs                  IS 'OCR可提取字段定义（字段池）';
COMMENT ON COLUMN ocr_field_defs.field_code       IS '字段编码（程序引用键）';
COMMENT ON COLUMN ocr_field_defs.field_name       IS '字段中文名（作为输出 JSON 的 key）';
COMMENT ON COLUMN ocr_field_defs.field_type       IS 'string/number/date/enum/array/object/boolean';
COMMENT ON COLUMN ocr_field_defs.field_desc       IS '字段描述（给大模型的提取提示）';
COMMENT ON COLUMN ocr_field_defs.enum_values      IS '枚举值JSON数组（field_type=enum时）';
COMMENT ON COLUMN ocr_field_defs.required         IS '是否必填';
COMMENT ON COLUMN ocr_field_defs.parent_id        IS '父字段ID（嵌套结构用）';
COMMENT ON COLUMN ocr_field_defs.system_locked    IS '系统保留字段，禁止删除/改code';

-- ------------------------------------------------------------
-- 输出结构（schema：字段组合 + 渲染后的JSON模板）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_schemas (
    id                  BIGSERIAL       PRIMARY KEY,
    recog_type_id       BIGINT          NOT NULL,
    schema_code         VARCHAR(64)     NOT NULL,
    schema_name         VARCHAR(100)    NOT NULL,
    schema_content      TEXT            NOT NULL,
    json_template       TEXT,
    field_desc_text     TEXT,
    version             INT             NOT NULL DEFAULT 1,
    is_default          BOOLEAN         NOT NULL DEFAULT FALSE,
    status              SMALLINT        NOT NULL DEFAULT 1,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT uk_ocr_schema_code UNIQUE (schema_code, version)
);

COMMENT ON TABLE  ocr_schemas                   IS 'OCR输出结构模板';
COMMENT ON COLUMN ocr_schemas.schema_content    IS '结构定义JSON（含fieldCodes）';
COMMENT ON COLUMN ocr_schemas.json_template     IS '渲染后的JSON输出模板/参考示例（给大模型看）';
COMMENT ON COLUMN ocr_schemas.field_desc_text   IS '渲染后的字段描述文本';

-- ------------------------------------------------------------
-- Prompt 模板（前导语 + 规则 + 关联结构；可多版本迭代）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_prompt_templates (
    id                  BIGSERIAL       PRIMARY KEY,
    recog_type_id       BIGINT          NOT NULL,
    schema_id           BIGINT,
    template_code       VARCHAR(64)     NOT NULL,
    template_name       VARCHAR(100)    NOT NULL,
    preamble            TEXT,
    rules               TEXT,
    version             INT             NOT NULL DEFAULT 1,
    is_default          BOOLEAN         NOT NULL DEFAULT FALSE,
    status              SMALLINT        NOT NULL DEFAULT 1,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT uk_ocr_prompt_template_code UNIQUE (template_code, version)
);

COMMENT ON TABLE  ocr_prompt_templates          IS 'OCR Prompt模板';
COMMENT ON COLUMN ocr_prompt_templates.preamble IS '系统角色/前导语';
COMMENT ON COLUMN ocr_prompt_templates.rules    IS '提取规则（输出红线）';

-- ------------------------------------------------------------
-- 识别任务（一次识别调用 = 一个任务）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_tasks (
    id                  BIGSERIAL       PRIMARY KEY,
    task_no             VARCHAR(40)     NOT NULL,
    user_id             BIGINT          NOT NULL,
    group_id            BIGINT,
    recog_type_id       BIGINT          NOT NULL,
    schema_id           BIGINT,
    prompt_template_id  BIGINT,
    image_refs          TEXT,
    task_status         VARCHAR(16)     NOT NULL DEFAULT 'PROCESSING',
    best_model_id       VARCHAR(64),
    best_model_name     VARCHAR(100),
    result_data         TEXT,
    quality_score       INT,
    confidence          NUMERIC(6,4),
    issues              TEXT,
    judge_passed        BOOLEAN,
    judge_detail        TEXT,
    prompt_tokens       INT             NOT NULL DEFAULT 0,
    completion_tokens   INT             NOT NULL DEFAULT 0,
    total_tokens        INT             NOT NULL DEFAULT 0,
    cost_amount         NUMERIC(12,6)   NOT NULL DEFAULT 0,
    latency_ms          BIGINT          NOT NULL DEFAULT 0,
    error_message       TEXT,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    updated_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT uk_ocr_task_no UNIQUE (task_no)
);

COMMENT ON TABLE  ocr_tasks                  IS 'OCR识别任务';
COMMENT ON COLUMN ocr_tasks.task_status      IS 'PROCESSING/SUCCESS/FAILED';
COMMENT ON COLUMN ocr_tasks.result_data      IS '最优识别结果JSON';
COMMENT ON COLUMN ocr_tasks.issues           IS '校验问题列表JSON';
COMMENT ON COLUMN ocr_tasks.judge_detail     IS 'LLM裁判明细JSON';

CREATE INDEX IF NOT EXISTS idx_ocr_tasks_user_created
    ON ocr_tasks (user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_ocr_tasks_type_created
    ON ocr_tasks (recog_type_id, created_at DESC);

-- ------------------------------------------------------------
-- 识别结果（每个模型一条）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_task_results (
    id                  BIGSERIAL       PRIMARY KEY,
    task_id             BIGINT          NOT NULL,
    model_id            VARCHAR(64)     NOT NULL,
    model_name          VARCHAR(100),
    result_data         TEXT,
    quality_score       INT,
    passed              BOOLEAN         NOT NULL DEFAULT FALSE,
    issues              TEXT,
    prompt_tokens       INT             NOT NULL DEFAULT 0,
    completion_tokens   INT             NOT NULL DEFAULT 0,
    total_tokens        INT             NOT NULL DEFAULT 0,
    cost_amount         NUMERIC(12,6)   NOT NULL DEFAULT 0,
    duration_ms         BIGINT          NOT NULL DEFAULT 0,
    success             BOOLEAN         NOT NULL DEFAULT FALSE,
    error_message       TEXT,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT fk_ocr_task_results_task FOREIGN KEY (task_id) REFERENCES ocr_tasks (id) ON DELETE CASCADE
);

COMMENT ON TABLE  ocr_task_results IS 'OCR各模型识别结果';

CREATE INDEX IF NOT EXISTS idx_ocr_task_results_task
    ON ocr_task_results (task_id);

-- ------------------------------------------------------------
-- 人工纠错（反馈闭环：纠错沉淀为 few-shot 示例与评测样本）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS ocr_corrections (
    id                  BIGSERIAL       PRIMARY KEY,
    task_id             BIGINT          NOT NULL,
    user_id             BIGINT          NOT NULL,
    corrected_data      TEXT            NOT NULL,
    correction_note     VARCHAR(500),
    used_as_example     BOOLEAN         NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMP       NOT NULL DEFAULT now(),
    CONSTRAINT fk_ocr_corrections_task FOREIGN KEY (task_id) REFERENCES ocr_tasks (id) ON DELETE CASCADE
);

COMMENT ON TABLE  ocr_corrections IS 'OCR人工纠错记录（反馈闭环）';

CREATE INDEX IF NOT EXISTS idx_ocr_corrections_task
    ON ocr_corrections (task_id);
CREATE INDEX IF NOT EXISTS idx_ocr_corrections_example
    ON ocr_corrections (used_as_example, created_at DESC);

-- ============================================================
-- 种子数据：通用识别（GENERAL）
-- 任意单据/文档/图片 → 中文 key JSON，结构按内容自由组织（无固定字段）
-- ============================================================

INSERT INTO ocr_recog_types (type_code, type_name, description, status, sort_order)
VALUES ('GENERAL', '通用识别', '通用单据/文档/图片识别：自动提取全部关键信息，输出 key 为中文、value 为值的 JSON，结构按内容自由组织', 1, 5)
ON CONFLICT (type_code) DO NOTHING;

-- 历史遗留的固定结构类型（如 ORDER）统一禁用，仅保留通用识别
UPDATE ocr_recog_types SET status = 0, updated_at = now() WHERE type_code = 'ORDER';

-- 通用类型不配置字段池（ocr_field_defs 无记录 → 后端走通用模式，结构由内容决定）

-- 通用输出结构（json_template 仅为参考示例，模型按图片实际内容自由组织）
INSERT INTO ocr_schemas (recog_type_id, schema_code, schema_name, schema_content, json_template, field_desc_text, version, is_default, status)
SELECT t.id, 'GENERAL_STANDARD', '通用识别结构',
$${"title":"通用识别","fieldCodes":[]}$$,
$${
  "单据类型": "发票",
  "单据编号": "INV-2026-0001",
  "开票日期": "2026-08-01",
  "买方": "示例公司 A",
  "卖方": "示例公司 B",
  "币种": "USD",
  "总金额": 1234.5,
  "明细": [
    { "品名": "示例商品", "规格": "", "数量": 10, "单价": 100, "金额": 1000 }
  ]
}$$,
'通用识别无固定必填字段；按图片实际内容提取，key 一律用中文，value 为对应值，结构可自由嵌套。',
1, TRUE, 1
FROM ocr_recog_types t WHERE t.type_code='GENERAL'
ON CONFLICT (schema_code, version) DO NOTHING;

-- 通用 Prompt 模板
INSERT INTO ocr_prompt_templates (recog_type_id, schema_id, template_code, template_name, preamble, rules, version, is_default, status)
SELECT t.id, s.id, 'GENERAL_V1', '通用识别 v1',
$$你是通用单据识别专家，负责把任意图片/文档（发票、订单、装箱单、合同、质检报告、报关单、运单、名片、截图等）中的信息准确提取为结构化 JSON。你熟悉各类业务单据的常见字段与表达方式，能区分"字段名"与"字段值"。$$,
$$提取要求：
1. 只输出 JSON，禁止输出 Markdown 代码块、注释或任何额外说明。
2. 输出 JSON 的 key 必须使用中文（如 单据编号、开票日期、买方、品名、数量、金额、备注），value 为对应字段的值；key 不要用英文或拼音。
3. 尽可能"完整"提取：不要只挑所谓"关键"字段，抬头/标题、各方名称与地址、联系方式、单号、日期、表格的每一行、备注、签章、页脚小字等都要尽量提取。
4. 结构不固定：按图片实际内容自由组织。单页信息少用扁平对象；多行同类信息（如商品清单、检验项目、尺码明细）必须逐行提取为数组，不要合并、不要只取首行；有关联关系的用对象嵌套。不要为了套模板而省略或编造字段。
5. 每个字段独立提取，禁止把一个值复制到多个不相关的字段（例如"总计/总金额"不能等于"数量"，应分别计算）。
6. 图片中确实不存在的信息不要输出，也不要输出空字段；严禁编造。
7. 日期统一为 YYYY-MM-DD；金额、数量等数字用数字类型，不要加千分位逗号或货币符号。
8. 可从图片标题/抬头推断单据类型（发票/订单/装箱单等）并输出"单据类型"字段。
9. 若图片是普通文字/聊天截图等非单据内容，也按内容完整提取关键信息组织为中文 key 的 JSON。$$,
1, TRUE, 1
FROM ocr_recog_types t
JOIN ocr_schemas s ON s.recog_type_id = t.id AND s.is_default = TRUE
WHERE t.type_code='GENERAL'
ON CONFLICT (template_code, version) DO UPDATE SET
    preamble = EXCLUDED.preamble,
    rules = EXCLUDED.rules,
    schema_id = EXCLUDED.schema_id,
    is_default = EXCLUDED.is_default,
    status = EXCLUDED.status;

-- 回填识别类型的默认 schema/prompt
UPDATE ocr_recog_types t
SET default_schema_id = (SELECT id FROM ocr_schemas s WHERE s.recog_type_id=t.id AND s.is_default=TRUE LIMIT 1),
    default_prompt_id = (SELECT id FROM ocr_prompt_templates p WHERE p.recog_type_id=t.id AND p.is_default=TRUE LIMIT 1)
WHERE t.type_code = 'GENERAL';
