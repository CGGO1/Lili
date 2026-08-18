<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { extractApiError } from '@/api/http'
import { fetchOcrTask, type OcrTaskDetail } from '@/api/ocr'
import OcrResultPanel from './components/OcrResultPanel.vue'

const route = useRoute()
const router = useRouter()

const taskId = Number(route.params.id)
const task = ref<OcrTaskDetail | null>(null)
const loading = ref(false)
const errorMessage = ref('')

async function loadTask() {
  loading.value = true
  errorMessage.value = ''
  try {
    task.value = await fetchOcrTask(taskId)
  } catch (err) {
    errorMessage.value = extractApiError(err, '加载任务详情失败')
  } finally {
    loading.value = false
  }
}

onMounted(loadTask)

const bestResult = computed(() => {
  const current = task.value
  if (!current || !current.resultData) return null
  let data: Record<string, unknown> | null = null
  try {
    data = JSON.parse(current.resultData) as Record<string, unknown>
  } catch {
    data = null
  }
  let issues: Array<{ field: string; code: string; message: string }> = []
  if (current.issues) {
    try {
      const parsed = JSON.parse(current.issues)
      if (Array.isArray(parsed)) issues = parsed
    } catch {
      issues = []
    }
  }
  return {
    modelId: current.bestModelId ?? '',
    modelName: current.bestModelName ?? '',
    data,
    qualityScore: current.qualityScore ?? 0,
    passed: current.taskStatus === 'SUCCESS',
    issues,
  }
})

const allResults = computed(() => {
  const current = task.value
  if (!current) return []
  return (current.results ?? []).map((r) => ({
    modelId: r.modelId,
    modelName: r.modelName,
    qualityScore: r.qualityScore ?? 0,
    passed: r.passed ?? false,
    success: r.success ?? false,
    costAmount: r.costAmount ?? null,
    durationMs: r.durationMs ?? null,
    errorMessage: r.errorMessage ?? null,
  }))
})

function formatTime(value?: string | null): string {
  if (!value) return '—'
  return new Date(value).toLocaleString('zh-CN', { hour12: false })
}
</script>

<template>
  <div class="ocr-page">
    <header class="ocr-page__header">
      <div>
        <h1 class="ocr-page__title">识别任务详情</h1>
        <p v-if="task" class="ocr-page__subtitle">
          {{ task.taskNo }} · {{ formatTime(task.createdAt) }}
        </p>
      </div>
      <div class="ocr-page__actions">
        <el-button @click="router.push('/app/ocr/tasks')">返回列表</el-button>
        <el-button @click="loadTask">刷新</el-button>
      </div>
    </header>

    <div v-if="loading && !task" class="ocr-state">
      <div class="ocr-state__spinner" />
      <p>正在加载任务详情...</p>
    </div>

    <el-alert
      v-else-if="errorMessage && !task"
      :title="errorMessage"
      type="error"
      :closable="false"
      show-icon
    />

    <section v-if="task" class="ocr-card">
      <OcrResultPanel
        :task-id="task.id"
        :task-no="task.taskNo"
        :success="task.taskStatus === 'SUCCESS'"
        :quality-score="task.qualityScore"
        :confidence="task.confidence"
        :judge-passed="task.judgePassed"
        :best-result="bestResult"
        :all-results="allResults"
        :error-message="task.errorMessage"
        :raw-result-json="task.resultData"
      />
    </section>
  </div>
</template>

<style scoped>
.ocr-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.ocr-page__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.ocr-page__title {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary);
  margin: 0;
}

.ocr-page__subtitle {
  margin: 6px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
  font-family: 'JetBrains Mono', monospace;
}

.ocr-page__actions {
  display: flex;
  gap: 10px;
}

.ocr-card {
  background: var(--surface-white);
  border: 1px solid var(--border-default);
  border-radius: 12px;
  box-shadow: var(--shadow-xs);
  padding: 20px;
}

.ocr-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 48px 0;
  color: var(--text-secondary);
}

.ocr-state__spinner {
  width: 26px;
  height: 26px;
  border: 3px solid var(--surface-muted);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: ocr-spin 0.8s linear infinite;
}

@keyframes ocr-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
