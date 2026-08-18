<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { fetchInfrastructure, type InfraComponent } from '@/api/monitor'
import { extractApiError } from '@/api/http'

const loading = ref(false)
const errorMsg = ref('')
const components = ref<InfraComponent[]>([])

const upCount = computed(() => components.value.filter((c) => c.status === 'UP').length)
const downCount = computed(
  () => components.value.filter((c) => c.status === 'DOWN' || c.status === 'DEGRADED').length,
)

const categoryLabel: Record<string, string> = {
  database: '数据库',
  vector: '向量库',
  cache: '缓存',
  search: '检索',
  mq: '消息队列',
  registry: '注册中心',
  inference: '推理服务',
  'object-storage': '对象存储',
}

function statusType(status: string): 'success' | 'warning' | 'danger' {
  if (status === 'UP') return 'success'
  if (status === 'DEGRADED') return 'warning'
  return 'danger'
}

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    components.value = await fetchInfrastructure()
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载中间件状态失败')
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
        <h2>中间件监控</h2>
        <p class="subtitle">docker 内各中间件与基础设施的运行状态（探活结果实时聚合）</p>
      </div>
      <div class="header-actions">
        <el-tag type="success" effect="light">正常 {{ upCount }}</el-tag>
        <el-tag type="danger" effect="light">异常 {{ downCount }}</el-tag>
        <el-button type="primary" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" />

    <el-card shadow="never">
      <el-table :data="components" v-loading="loading" stripe>
        <el-table-column label="组件" min-width="200">
          <template #default="{ row }">
            <div class="comp-name">{{ row.name }}</div>
            <el-tag size="small" effect="plain">{{ categoryLabel[row.category] ?? row.category }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="endpoint" label="访问端点" min-width="200" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" effect="dark">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="探活耗时" width="120">
          <template #default="{ row }">
            {{ row.latencyMs != null ? row.latencyMs + ' ms' : '-' }}
          </template>
        </el-table-column>
        <el-table-column label="关键指标" min-width="260">
          <template #default="{ row }">
            <template v-if="row.metrics && Object.keys(row.metrics).length">
              <el-tag
                v-for="(val, key) in row.metrics"
                :key="key"
                size="small"
                class="metric-tag"
                effect="plain"
              >
                {{ key }}: {{ val }}
              </el-tag>
            </template>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="240">
          <template #default="{ row }">
            <span :class="row.message ? 'err-msg' : 'muted'">{{ row.message ?? '-' }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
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
.comp-name {
  font-weight: 600;
  margin-bottom: 4px;
}
.metric-tag {
  margin: 2px 4px 2px 0;
}
.muted {
  color: var(--el-text-color-placeholder);
}
.err-msg {
  color: var(--el-color-danger);
  font-size: 13px;
}
</style>
