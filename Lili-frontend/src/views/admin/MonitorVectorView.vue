<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { fetchVectorCollections, type VectorCollection } from '@/api/monitor'
import { extractApiError } from '@/api/http'

const loading = ref(false)
const errorMsg = ref('')
const collections = ref<VectorCollection[]>([])

const totalVectors = computed(() =>
  collections.value.reduce((sum, c) => sum + (c.entityCount ?? 0), 0),
)

async function load() {
  loading.value = true
  errorMsg.value = ''
  try {
    collections.value = await fetchVectorCollections()
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载向量监控失败')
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
        <h2>向量监控</h2>
        <p class="subtitle">Milvus 向量库各 collection 的实体数量与维度（直连向量库获取真实结果）</p>
      </div>
      <div class="header-actions">
        <el-tag type="info" effect="light">集合数 {{ collections.length }}</el-tag>
        <el-tag type="primary" effect="light">向量总数 {{ totalVectors.toLocaleString() }}</el-tag>
        <el-button type="primary" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" />

    <el-card shadow="never">
      <el-table :data="collections" v-loading="loading" stripe>
        <el-table-column prop="name" label="Collection" min-width="240" />
        <el-table-column label="实体（向量）数" min-width="160">
          <template #default="{ row }">
            {{ row.entityCount != null ? row.entityCount.toLocaleString() : '-' }}
          </template>
        </el-table-column>
        <el-table-column label="维度" width="120">
          <template #default="{ row }">{{ row.dimension ?? '-' }}</template>
        </el-table-column>
        <el-table-column prop="indexType" label="索引类型" width="160">
          <template #default="{ row }">{{ row.indexType ?? '-' }}</template>
        </el-table-column>
        <el-table-column prop="indexState" label="索引状态" width="140">
          <template #default="{ row }">
            <el-tag v-if="row.indexState" size="small" effect="plain">{{ row.indexState }}</el-tag>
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
.muted {
  color: var(--el-text-color-placeholder);
}
.err-msg {
  color: var(--el-color-danger);
  font-size: 13px;
}
</style>
