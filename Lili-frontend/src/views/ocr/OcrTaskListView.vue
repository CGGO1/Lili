<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { extractApiError } from '@/api/http'
import { fetchOcrTasks, type OcrTaskItem } from '@/api/ocr'

const router = useRouter()

const tasks = ref<OcrTaskItem[]>([])
const loading = ref(false)
const errorMessage = ref('')

async function loadTasks() {
  loading.value = true
  errorMessage.value = ''
  try {
    tasks.value = await fetchOcrTasks()
  } catch (err) {
    errorMessage.value = extractApiError(err, '加载识别历史失败')
  } finally {
    loading.value = false
  }
}

onMounted(loadTasks)

function formatTime(value?: string | null): string {
  if (!value) return '—'
  return new Date(value).toLocaleString('zh-CN', { hour12: false })
}

function statusType(status: string): 'success' | 'danger' | 'warning' {
  if (status === 'SUCCESS') return 'success'
  if (status === 'FAILED') return 'danger'
  return 'warning'
}

function scoreColor(score?: number | null): string {
  if (score == null) return 'var(--text-muted)'
  if (score >= 85) return 'var(--el-color-success)'
  if (score >= 60) return 'var(--el-color-warning)'
  return 'var(--el-color-danger)'
}
</script>

<template>
  <div class="ocr-page">
    <header class="ocr-page__header">
      <div>
        <h1 class="ocr-page__title">识别历史</h1>
        <p class="ocr-page__subtitle">最近 50 条识别任务，点击查看详情或进行纠错反馈。</p>
      </div>
      <div class="ocr-page__actions">
        <el-button @click="loadTasks">刷新</el-button>
        <el-button type="primary" @click="router.push('/app/ocr')">新建识别</el-button>
      </div>
    </header>

    <section class="ocr-card">
      <div v-if="loading && tasks.length === 0" class="ocr-state">
        <div class="ocr-state__spinner" />
        <p>正在加载识别历史...</p>
      </div>

      <el-alert
        v-else-if="errorMessage && tasks.length === 0"
        :title="errorMessage"
        type="error"
        :closable="false"
        show-icon
      />

      <div v-else-if="tasks.length === 0" class="ocr-state">
        <p>暂无识别记录，去上传一张图片试试。</p>
        <el-button type="primary" plain @click="router.push('/app/ocr')">去识别</el-button>
      </div>

      <el-table
        v-else
        :data="tasks"
        border
        stripe
        class="ocr-table"
        @row-click="(row: OcrTaskItem) => router.push(`/app/ocr/tasks/${row.id}`)"
      >
        <el-table-column prop="taskNo" label="任务编号" min-width="190">
          <template #default="{ row }">
            <span class="ocr-table__taskno">{{ row.taskNo }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="recogTypeCode" label="类型" width="90" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.taskStatus)" size="small">
              {{ row.taskStatus }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="评分" width="90">
          <template #default="{ row }">
            <span class="ocr-table__score" :style="{ color: scoreColor(row.qualityScore) }">
              {{ row.qualityScore ?? '—' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="置信度" width="100">
          <template #default="{ row }">
            {{ row.confidence != null ? (row.confidence * 100).toFixed(1) + '%' : '—' }}
          </template>
        </el-table-column>
        <el-table-column label="LLM 裁判" width="110">
          <template #default="{ row }">
            <el-tag
              v-if="row.judgePassed != null"
              :type="row.judgePassed ? 'success' : 'warning'"
              size="small"
            >
              {{ row.judgePassed ? '通过' : '未通过' }}
            </el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column prop="bestModelName" label="最优模型" min-width="160" show-overflow-tooltip />
        <el-table-column label="时间" min-width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click.stop="router.push(`/app/ocr/tasks/${row.id}`)">
              详情
            </el-button>
          </template>
        </el-table-column>
      </el-table>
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

.ocr-table {
  cursor: pointer;
}

.ocr-table__taskno {
  font-family: 'JetBrains Mono', monospace;
  font-size: 12px;
  color: var(--text-primary);
}

.ocr-table__score {
  font-weight: 700;
  font-variant-numeric: tabular-nums;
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
