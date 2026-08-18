<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { fetchAgentMonitor, type AgentMonitor } from '@/api/monitor'
import { extractApiError } from '@/api/http'

const loading = ref(false)
const errorMsg = ref('')
const days = ref(7)
const data = ref<AgentMonitor | null>(null)

const dayOptions = [
  { label: '近 7 天', value: 7 },
  { label: '近 14 天', value: 14 },
  { label: '近 30 天', value: 30 },
]

const toolModeLabel: Record<string, string> = {
  CHAT: '纯对话',
  KB_SEARCH: '知识库检索',
}

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    data.value = await fetchAgentMonitor(days.value)
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载 Agent 监控失败')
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
        <h2>Agent 功能监控</h2>
        <p class="subtitle">ReAct Agent 的调用次数、工具调用、耗时与成功率（数据来自 qa-service 埋点）</p>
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
            <div class="stat-label">总调用次数</div>
            <div class="stat-value">{{ data.totalCalls }}</div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">成功率</div>
            <div class="stat-value" :class="data.successRate >= 95 ? 'ok' : 'warn'">
              {{ data.successRate }}%
            </div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">平均耗时</div>
            <div class="stat-value">{{ data.avgLatencyMs ?? '-' }}<small> ms</small></div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">工具调用总数</div>
            <div class="stat-value">{{ data.totalToolCalls }}</div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">平均每次工具调用</div>
            <div class="stat-value">{{ data.avgToolCallsPerCall }}</div>
          </el-card>
        </el-col>
        <el-col :span="4">
          <el-card shadow="never" class="stat-card">
            <div class="stat-label">失败次数</div>
            <div class="stat-value" :class="data.failedCalls > 0 ? 'warn' : 'ok'">
              {{ data.failedCalls }}
            </div>
          </el-card>
        </el-col>
      </el-row>

      <el-card shadow="never" class="block">
        <template #header><span class="block-title">按工具模式统计</span></template>
        <el-table :data="data.byToolMode" v-loading="loading" stripe>
          <el-table-column label="工具模式" min-width="160">
            <template #default="{ row }">
              <el-tag effect="plain">{{ toolModeLabel[row.toolMode] ?? row.toolMode }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="calls" label="调用次数" width="120" />
          <el-table-column label="成功率" width="140">
            <template #default="{ row }">
              <el-progress
                :percentage="Math.min(100, row.successRate)"
                :status="row.successRate >= 95 ? 'success' : row.successRate >= 80 ? '' : 'exception'"
                :stroke-width="14"
              />
            </template>
          </el-table-column>
          <el-table-column label="平均耗时" width="120">
            <template #default="{ row }">{{ row.avgLatencyMs ?? '-' }} ms</template>
          </el-table-column>
          <el-table-column prop="totalToolCalls" label="工具调用数" width="120" />
        </el-table>
      </el-card>

      <el-card shadow="never" class="block">
        <template #header><span class="block-title">近期失败记录</span></template>
        <el-table :data="data.recentFailures" stripe empty-text="近周期内无失败记录">
          <el-table-column prop="endpoint" label="端点" min-width="200" />
          <el-table-column label="失败原因" min-width="320">
            <template #default="{ row }">
              <span class="err-msg">{{ row.errorMessage ?? '-' }}</span>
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
.err-msg {
  color: var(--el-color-danger);
  font-size: 13px;
}
</style>
