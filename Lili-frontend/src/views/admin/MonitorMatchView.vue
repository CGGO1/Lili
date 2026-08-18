<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { fetchMatchMonitor, type MatchMonitor } from '@/api/monitor'
import { extractApiError } from '@/api/http'

const loading = ref(false)
const errorMsg = ref('')
const days = ref(7)
const data = ref<MatchMonitor | null>(null)

const dayOptions = [
  { label: '近 7 天', value: 7 },
  { label: '近 14 天', value: 14 },
  { label: '近 30 天', value: 30 },
]

const levelOrder = ['NONE', 'WEAK', 'PARTIAL', 'SUFFICIENT']
const levelLabel: Record<string, string> = {
  NONE: '无证据',
  WEAK: '弱证据',
  PARTIAL: '部分证据',
  SUFFICIENT: '充分证据',
}
const levelType: Record<string, 'info' | 'warning' | 'primary' | 'success'> = {
  NONE: 'info',
  WEAK: 'warning',
  PARTIAL: 'primary',
  SUFFICIENT: 'success',
}

const levelRows = computed(() => {
  if (!data.value) return []
  const dist = data.value.evidenceLevelDistribution ?? {}
  const total = levelOrder.reduce((s, k) => s + (dist[k] ?? 0), 0) || 1
  return levelOrder.map((k) => {
    const count = dist[k] ?? 0
    return { key: k, label: levelLabel[k], count, percent: Math.round((count / total) * 1000) / 10 }
  })
})

const sourceRows = computed(() => {
  if (!data.value) return []
  const dist = data.value.sourceDistribution ?? {}
  const map: Record<string, string> = { BOTH: '双通道融合', VECTOR: '纯向量', KEYWORD: '纯关键词' }
  const total = Object.values(dist).reduce((s, v) => s + (v ?? 0), 0) || 1
  return Object.keys(dist).map((k) => {
    const count = dist[k] ?? 0
    return { key: k, label: map[k] ?? k, count, percent: Math.round((count / total) * 1000) / 10 }
  })
})

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    data.value = await fetchMatchMonitor(days.value)
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载匹配度监控失败')
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div class="monitor-page">
    <div class="page-header">
      <div>
        <h2>匹配度监控</h2>
        <p class="subtitle">RAG 检索链路的召回命中率、匹配分数分布与证据充分度（数据来自 qa-service 检索埋点）</p>
      </div>
      <div class="header-actions">
        <el-select v-model="days" style="width: 120px" @change="load">
          <el-option v-for="o in dayOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
        <el-button type="primary" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" />

    <template v-if="data">
      <el-row :gutter="16" class="stat-row">
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">总检索次数</div>
            <div class="stat-value">{{ data.totalRetrievals }}</div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">召回命中率</div>
            <div class="stat-value" :class="data.recallHitRate >= 90 ? 'ok' : 'warn'">
              {{ data.recallHitRate }}%
            </div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">平均最高匹配分</div>
            <div class="stat-value">{{ data.avgTopScore ?? '-' }}</div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">平均匹配分</div>
            <div class="stat-value">{{ data.avgScore ?? '-' }}</div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">平均检索耗时</div>
            <div class="stat-value">{{ data.avgLatencyMs ?? '-' }}<small> ms</small></div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">命中召回次数</div>
            <div class="stat-value ok">{{ data.recallHitCount }}</div>
          </el-card>
        </el-col>
      </el-row>

      <el-row :gutter="16">
        <el-col :span="12">
          <el-card shadow="never" class="block">
            <template #header><span class="block-title">证据充分度分布</span></template>
            <div v-for="row in levelRows" :key="row.key" class="bar-row">
              <span class="bar-label">
                <el-tag :type="levelType[row.key]" size="small" effect="plain">{{ row.label }}</el-tag>
              </span>
              <el-progress
                :percentage="row.percent"
                :stroke-width="14"
                class="bar-progress"
              />
              <span class="bar-count">{{ row.count }}</span>
            </div>
          </el-card>
        </el-col>
        <el-col :span="12">
          <el-card shadow="never" class="block">
            <template #header><span class="block-title">检索来源融合分布</span></template>
            <div v-for="row in sourceRows" :key="row.key" class="bar-row">
              <span class="bar-label">{{ row.label }}</span>
              <el-progress
                :percentage="row.percent"
                :stroke-width="14"
                class="bar-progress"
              />
              <span class="bar-count">{{ row.count }}</span>
            </div>
          </el-card>
        </el-col>
      </el-row>

      <el-card shadow="never" class="block">
        <template #header><span class="block-title">匹配分数区间分布</span></template>
        <el-table :data="data.scoreBuckets" stripe>
          <el-table-column prop="range" label="分数区间" min-width="160" />
          <el-table-column prop="count" label="检索次数" width="140" />
        </el-table>
      </el-card>

      <el-card shadow="never" class="block">
        <template #header><span class="block-title">近期低匹配度记录</span></template>
        <el-table :data="data.recentLowMatch" stripe empty-text="近周期内无低匹配记录">
          <el-table-column label="群组 ID" width="140">
            <template #default="{ row }">{{ row.groupId ?? '-' }}</template>
          </el-table-column>
          <el-table-column label="最高匹配分" width="140">
            <template #default="{ row }">
              <span :class="row.topScore != null && row.topScore < 0.5 ? 'warn' : ''">
                {{ row.topScore ?? '-' }}
              </span>
            </template>
          </el-table-column>
          <el-table-column label="证据等级" width="140">
            <template #default="{ row }">
              <el-tag :type="levelType[row.evidenceLevel] ?? 'info'" size="small" effect="plain">
                {{ levelLabel[row.evidenceLevel] ?? row.evidenceLevel ?? '-' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="时间" min-width="180">
            <template #default="{ row }">{{ row.occurredAt ?? '-' }}</template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <el-empty v-else-if="!loading && !errorMsg" description="暂无数据" />
  </div>
</template>

<style scoped>
.monitor-page {
  padding: 8px 4px;
}
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  margin-bottom: 16px;
}
.page-header h2 {
  margin: 0 0 4px;
}
.subtitle {
  margin: 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.header-actions {
  display: flex;
  gap: 8px;
  align-items: center;
}
.stat-row {
  margin-bottom: 16px;
}
.stat-card {
  text-align: center;
}
.stat-label {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  margin-bottom: 8px;
}
.stat-value {
  font-size: 26px;
  font-weight: 700;
}
.stat-value small {
  font-size: 13px;
  font-weight: 400;
  color: var(--el-text-color-secondary);
}
.stat-value.ok {
  color: var(--el-color-success);
}
.stat-value.warn {
  color: var(--el-color-danger);
}
.block {
  margin-bottom: 16px;
}
.block-title {
  font-weight: 600;
}
.bar-row {
  display: flex;
  align-items: center;
  margin-bottom: 12px;
}
.bar-label {
  width: 120px;
  flex-shrink: 0;
  font-size: 13px;
}
.bar-progress {
  flex: 1;
  margin: 0 12px;
}
.bar-count {
  width: 64px;
  text-align: right;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.warn {
  color: var(--el-color-danger);
  font-weight: 600;
}
</style>
