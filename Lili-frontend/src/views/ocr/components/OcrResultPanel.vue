<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { extractApiError } from '@/api/http'
import { submitOcrCorrection, type OcrBestResult, type OcrModelSummary } from '@/api/ocr'

const props = defineProps<{
  taskId: number
  taskNo: string
  success: boolean
  qualityScore?: number | null
  confidence?: number | null
  judgePassed?: boolean | null
  bestResult?: OcrBestResult | null
  allResults?: OcrModelSummary[]
  errorMessage?: string | null
  /** 原始结果 JSON 文本（用于纠错编辑框） */
  rawResultJson?: string | null
}>()

// ── 结果 JSON 展示 ──
const prettyResult = computed(() => {
  if (props.rawResultJson) {
    try {
      return JSON.stringify(JSON.parse(props.rawResultJson), null, 2)
    } catch {
      return props.rawResultJson
    }
  }
  if (props.bestResult?.data) {
    return JSON.stringify(props.bestResult.data, null, 2)
  }
  return ''
})

const topFields = computed(() => {
  const data = props.bestResult?.data
  if (!data) return []
  return Object.entries(data)
    .filter(([, value]) => !Array.isArray(value) && typeof value !== 'object')
    .map(([key, value]) => ({ key, value: String(value ?? '') }))
})

const fieldCount = computed(() => {
  const data = props.bestResult?.data
  return data && typeof data === 'object' ? Object.keys(data).length : 0
})

// ── 纠错（反馈闭环） ──
const correctionVisible = ref(false)
const correctionJson = ref('')
const correctionNote = ref('')
const correctionSaving = ref(false)

function openCorrection() {
  correctionJson.value = prettyResult.value
  correctionNote.value = ''
  correctionVisible.value = true
}

async function handleSubmitCorrection() {
  let parsed: Record<string, unknown>
  try {
    parsed = JSON.parse(correctionJson.value)
  } catch {
    ElMessage.error('修正结果不是合法 JSON，请检查格式')
    return
  }
  correctionSaving.value = true
  try {
    await submitOcrCorrection({
      taskId: props.taskId,
      correctedData: parsed,
      correctionNote: correctionNote.value.trim() || undefined,
    })
    correctionVisible.value = false
    ElMessage.success('纠错已保存，将自动沉淀为后续识别的 few-shot 示例')
  } catch (err) {
    ElMessage.error(extractApiError(err, '提交纠错失败'))
  } finally {
    correctionSaving.value = false
  }
}

function scoreColor(score?: number | null): string {
  if (score == null) return 'var(--text-muted)'
  if (score >= 85) return 'var(--el-color-success)'
  if (score >= 60) return 'var(--el-color-warning)'
  return 'var(--el-color-danger)'
}
</script>

<template>
  <div class="ocr-result-panel">
    <!-- 头部：任务信息 + 状态 -->
    <div class="ocr-result-panel__head">
      <div>
        <div class="ocr-result-panel__taskno">{{ taskNo }}</div>
        <div class="ocr-result-panel__meta">
          <el-tag :type="success ? 'success' : 'danger'" size="small" effect="light">
            {{ success ? '识别通过' : '未通过' }}
          </el-tag>
          <el-tag v-if="judgePassed != null" :type="judgePassed ? 'success' : 'warning'" size="small">
            LLM 裁判{{ judgePassed ? '通过' : '未通过' }}
          </el-tag>
          <el-tag v-if="bestResult" size="small" effect="plain">{{ bestResult.modelName }}</el-tag>
        </div>
      </div>
      <el-button v-if="prettyResult" type="primary" plain size="small" @click="openCorrection">
        纠错反馈
      </el-button>
    </div>

    <!-- 分数卡片 -->
    <div v-if="qualityScore != null" class="ocr-result-panel__cards">
      <div class="ocr-result-panel__card">
        <div class="ocr-result-panel__card-label">综合评分</div>
        <div class="ocr-result-panel__card-score" :style="{ color: scoreColor(qualityScore) }">
          {{ qualityScore }}
        </div>
      </div>
      <div class="ocr-result-panel__card">
        <div class="ocr-result-panel__card-label">置信度</div>
        <div class="ocr-result-panel__card-score">
          {{ confidence != null ? (confidence * 100).toFixed(1) + '%' : '—' }}
        </div>
      </div>
      <div class="ocr-result-panel__card">
        <div class="ocr-result-panel__card-label">字段数</div>
        <div class="ocr-result-panel__card-score">{{ fieldCount }}</div>
      </div>
    </div>

    <!-- 校验问题 -->
    <div v-if="bestResult && bestResult.issues.length > 0" class="ocr-result-panel__issues">
      <el-alert
        v-for="(issue, idx) in bestResult.issues"
        :key="idx"
        :title="`${issue.field}：${issue.message}`"
        type="warning"
        :closable="false"
        show-icon
      />
    </div>
    <el-alert
      v-if="!success && errorMessage"
      :title="errorMessage"
      type="error"
      :closable="false"
      show-icon
    />

    <!-- 顶层字段速览 -->
    <div v-if="topFields.length > 0" class="ocr-result-panel__fields">
      <div class="ocr-result-panel__section-title">关键字段</div>
      <div class="ocr-result-panel__grid">
        <div v-for="field in topFields" :key="field.key" class="ocr-result-panel__grid-item">
          <span class="ocr-result-panel__grid-key">{{ field.key }}</span>
          <span class="ocr-result-panel__grid-value">{{ field.value || '—' }}</span>
        </div>
      </div>
    </div>

    <!-- 完整 JSON -->
    <div v-if="prettyResult" class="ocr-result-panel__json">
      <div class="ocr-result-panel__section-title">识别结果（JSON）</div>
      <pre class="ocr-result-panel__pre">{{ prettyResult }}</pre>
    </div>

    <!-- 各模型结果 -->
    <div v-if="allResults && allResults.length > 0" class="ocr-result-panel__models">
      <div class="ocr-result-panel__section-title">各模型结果</div>
      <el-table :data="allResults" size="small" border>
        <el-table-column prop="modelName" label="模型" min-width="160" />
        <el-table-column label="评分" width="90">
          <template #default="{ row }">
            <span :style="{ color: scoreColor(row.qualityScore) }">{{ row.qualityScore ?? '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="通过" width="80">
          <template #default="{ row }">
            <el-tag :type="row.passed ? 'success' : 'danger'" size="small">
              {{ row.passed ? '是' : '否' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="耗时(ms)" width="110">
          <template #default="{ row }">{{ row.durationMs ?? '—' }}</template>
        </el-table-column>
        <el-table-column prop="errorMessage" label="说明" min-width="180" show-overflow-tooltip />
      </el-table>
    </div>

    <!-- 纠错弹窗 -->
    <el-dialog v-model="correctionVisible" title="人工纠错（反馈闭环）" width="720px" append-to-body>
      <p class="ocr-result-panel__dialog-hint">
        修正后的结果将沉淀为后续识别的 few-shot 示例与评测样本，请保证 JSON 结构与识别结果一致。
      </p>
      <el-input
        v-model="correctionJson"
        type="textarea"
        :rows="14"
        class="ocr-result-panel__dialog-input"
        spellcheck="false"
      />
      <el-input
        v-model="correctionNote"
        placeholder="纠错说明（可选），例如：总金额应为明细之和 14850"
        class="ocr-result-panel__dialog-note"
      />
      <template #footer>
        <el-button @click="correctionVisible = false">取消</el-button>
        <el-button type="primary" :loading="correctionSaving" @click="handleSubmitCorrection">
          提交纠错
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.ocr-result-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.ocr-result-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.ocr-result-panel__taskno {
  font-family: 'JetBrains Mono', monospace;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-primary);
}

.ocr-result-panel__meta {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}

.ocr-result-panel__cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 12px;
}

.ocr-result-panel__card {
  background: var(--surface-subtle);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  padding: 14px 16px;
}

.ocr-result-panel__card-label {
  font-size: 12px;
  color: var(--text-muted);
}

.ocr-result-panel__card-score {
  margin-top: 6px;
  font-size: 26px;
  font-weight: 700;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.ocr-result-panel__issues {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ocr-result-panel__section-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-secondary);
  margin-bottom: 8px;
}

.ocr-result-panel__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 8px;
}

.ocr-result-panel__grid-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  background: var(--surface-subtle);
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  padding: 8px 10px;
}

.ocr-result-panel__grid-key {
  font-size: 11px;
  color: var(--text-muted);
  font-family: 'JetBrains Mono', monospace;
}

.ocr-result-panel__grid-value {
  font-size: 13px;
  color: var(--text-primary);
  word-break: break-all;
}

.ocr-result-panel__pre {
  background: var(--surface-subtle);
  border: 1px solid var(--border-subtle);
  border-radius: 10px;
  padding: 14px;
  max-height: 420px;
  overflow: auto;
  font-family: 'JetBrains Mono', monospace;
  font-size: 12px;
  line-height: 1.55;
  color: var(--text-primary);
  white-space: pre-wrap;
  word-break: break-word;
}

.ocr-result-panel__dialog-hint {
  color: var(--text-secondary);
  font-size: 13px;
  margin: 0 0 10px;
}

.ocr-result-panel__dialog-note {
  margin-top: 10px;
}
</style>
