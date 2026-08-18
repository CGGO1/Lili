<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount, nextTick, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import * as echarts from 'echarts'
import {
  fetchDocumentGraph,
  fetchDocuments,
  triggerGraphGeneration,
  fetchGraphData,
  type GraphData,
  type DocGraphInfo,
} from '@/api/graph'
import { fetchGroups, type GroupItem } from '@/api/group'
import { extractApiError } from '@/api/http'
import type { EChartsOption } from 'echarts'

const route = useRoute()
const router = useRouter()

// 真实协作小组（来自群组服务，已按当前用户成员资格过滤）
const groupOptions = ref<GroupItem[]>([])
const selectedGroupId = ref<number | null>(null)

// 该小组下已生成图谱的文档（按文件名）
const docs = ref<DocGraphInfo[]>([])
const selectedDocId = ref<number | null>(null)
const selectedFileName = ref<string>('')

// 汇总模式：true = 查看分组下全部文档合并的总览
const overviewMode = ref(false)

const loading = ref(false)
const errorMsg = ref('')
// graphEmpty：当前文档图谱为空（含功能上线前的老文档）→ 显示「生成图谱」入口
const graphEmpty = ref(false)
// generatingIds：正在进行异步生成的文档 ID（前端本地状态，未持久化；刷新后清空 → 按未生成处理）
const generatingIds = ref<number[]>([])
// genStartAt：各文档异步生成的开始时间，用于超时保护（避免「生成中」永久卡住）
const genStartAt = new Map<number, number>()
// pollTimer：轮询图谱生成结果的定时器
let pollTimer: number | null = null

const chartEl = ref<HTMLDivElement | null>(null)
let chart: echarts.ECharts | null = null

async function loadGroups() {
  try {
    const res = await fetchGroups()
    groupOptions.value = [...res.ownedGroups, ...res.joinedGroups]
    // 深链：路由带 groupId 时优先选中
    const qGroup = route.query.groupId ? Number(route.query.groupId) : null
    if (qGroup && groupOptions.value.some((g) => g.groupId === qGroup)) {
      selectedGroupId.value = qGroup
    } else if (selectedGroupId.value == null && groupOptions.value.length > 0) {
      selectedGroupId.value = groupOptions.value[0].groupId
    }
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载协作小组失败')
  }
}

async function loadDocs() {
  if (selectedGroupId.value == null) {
    docs.value = []
    return
  }
  try {
    docs.value = await fetchDocuments(selectedGroupId.value)
    // 深链：路由带 docId 时自动选中并加载
    const qDoc = route.query.docId ? Number(route.query.docId) : null
    if (qDoc != null) {
      selectedDocId.value = qDoc
      const d = docs.value.find((x) => x.documentId === qDoc)
      selectedFileName.value = d?.fileName ?? ''
      overviewMode.value = false
      await loadDocGraph(qDoc)
    }
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载文档图谱列表失败')
  }
}

async function loadDocGraph(docId: number) {
  if (selectedGroupId.value == null) return
  loading.value = true
  errorMsg.value = ''
  try {
    const data = await fetchDocumentGraph(selectedGroupId.value, docId)
    render(data)
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载文档图谱失败')
  } finally {
    loading.value = false
  }
}

async function loadOverview() {
  if (selectedGroupId.value == null) return
  loading.value = true
  errorMsg.value = ''
  try {
    const data = await fetchGraphData(String(selectedGroupId.value), 400)
    render(data)
  } catch (e) {
    errorMsg.value = extractApiError(e, '加载分组总览失败')
  } finally {
    loading.value = false
  }
}

function selectDoc(doc: DocGraphInfo) {
  selectedDocId.value = doc.documentId
  selectedFileName.value = doc.fileName
  overviewMode.value = false
  router.replace({ query: { groupId: String(selectedGroupId.value), docId: String(doc.documentId) } })
  loadDocGraph(doc.documentId)
}

function selectOverview() {
  selectedDocId.value = null
  selectedFileName.value = ''
  overviewMode.value = true
  router.replace({ query: { groupId: String(selectedGroupId.value) } })
  loadOverview()
}

// 生成 / 重新生成图谱：仅投递 MQ 异步触发，前端轮询结果（LLM 抽取耗时分钟级）
async function generateGraph(docId?: number) {
  const id = docId ?? selectedDocId.value
  if (selectedGroupId.value == null || id == null) return
  errorMsg.value = ''
  try {
    await triggerGraphGeneration(id, selectedGroupId.value)
    if (!generatingIds.value.includes(id)) {
      generatingIds.value = [...generatingIds.value, id]
    }
    genStartAt.set(id, Date.now())
    startPolling()
  } catch (e) {
    errorMsg.value = extractApiError(e, '触发图谱生成失败')
  }
}

// 列表中的「生成图谱 / 重新生成」按钮
async function regenerate(docId: number) {
  await generateGraph(docId)
}

// 轮询生成结果：每 3s 检查 generatingIds 中的文档是否已生成完成
function startPolling() {
  if (pollTimer != null) return
  pollTimer = window.setInterval(pollOnce, 3000)
}

async function pollOnce() {
  if (selectedGroupId.value == null) {
    stopPolling()
    return
  }
  const ids = generatingIds.value
  if (ids.length === 0) {
    stopPolling()
    return
  }
  for (const id of ids) {
    // 超时保护：超过 3 分钟仍未生成则视为失败，避免「生成中」永久卡住
    if (Date.now() - (genStartAt.get(id) ?? 0) > 180000) {
      generatingIds.value = generatingIds.value.filter((x) => x !== id)
      genStartAt.delete(id)
      errorMsg.value = `文档 ${id} 图谱生成超时，请点击「生成图谱」重试`
      continue
    }
    try {
      const data = await fetchDocumentGraph(selectedGroupId.value, id)
      if ((data.nodes ?? []).length > 0) {
        // 该文档已生成完成
        generatingIds.value = generatingIds.value.filter((x) => x !== id)
        genStartAt.delete(id)
        if (selectedDocId.value === id) {
          render(data)
          graphEmpty.value = false
        }
      }
    } catch (e) {
      // 轮询异常（如消费者未运行）则停止该文档轮询，避免死循环
      generatingIds.value = generatingIds.value.filter((x) => x !== id)
      genStartAt.delete(id)
      errorMsg.value = extractApiError(e, '图谱生成轮询失败')
    }
  }
  // 刷新左侧列表计数（已生成文档会显示节点数）
  await loadDocs().catch(() => {})
  if (generatingIds.value.length === 0) stopPolling()
}

function stopPolling() {
  if (pollTimer != null) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function render(data: GraphData) {
  if (!chart) return
  const nodes = data.nodes ?? []
  const links = data.links ?? []
  // 空图谱标记：决定右侧是否显示「生成图谱」入口
  graphEmpty.value = nodes.length === 0
  const types = Array.from(new Set(nodes.map((n) => n.type)))
  const categories = types.map((t) => ({ name: t }))
  const option: EChartsOption = {
    tooltip: {
      formatter: (p: any) => {
        if (p.dataType === 'edge') return `${p.data.source} —${p.data.type ?? ''}→ ${p.data.target}`
        return `${p.data.name}（${p.data.value ?? ''}）`
      },
    },
    legend: [{ data: types, top: 8 }],
    series: [
      {
        type: 'graph',
        layout: 'force',
        roam: true,
        draggable: true,
        label: { show: true, position: 'right', fontSize: 12 },
        edgeLabel: { show: true, formatter: (p: any) => p.data.type ?? '' },
        data: nodes.map((n) => ({
          id: n.id,
          name: n.name,
          category: n.type,
          value: n.type,
        })),
        links: links.map((l) => ({
          source: l.source,
          target: l.target,
          type: l.type,
        })),
        categories,
        force: { repulsion: 160, edgeLength: 120, gravity: 0.08 },
        emphasis: { focus: 'adjacency' },
        lineStyle: { color: 'source', curveness: 0.15, opacity: 0.7 },
      },
    ],
  }
  chart.setOption(option, true)
  chart?.resize()
}

function resizeChart() {
  chart?.resize()
}
window.addEventListener('resize', resizeChart)

// 切换小组时重置并重新加载文档列表
watch(selectedGroupId, async (gid) => {
  if (gid == null) return
  selectedDocId.value = null
  selectedFileName.value = ''
  overviewMode.value = false
  router.replace({ query: { groupId: String(gid) } })
  await loadDocs()
  if (docs.value.length > 0) {
    selectDoc(docs.value[0])
  } else {
    chart?.clear()
  }
})

onMounted(async () => {
  await nextTick()
  if (chartEl.value) {
    chart = echarts.init(chartEl.value)
  }
  await loadGroups()
  if (selectedGroupId.value != null) {
    await loadDocs()
    if (selectedDocId.value == null && docs.value.length > 0) {
      selectDoc(docs.value[0])
    }
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeChart)
  stopPolling()
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div class="graph-page">
    <div class="page-header">
      <div>
        <h2>知识图谱</h2>
        <p class="subtitle">
          文档处理完成后自动按文件名生成图谱；下方按协作小组聚合，点击文档即可查看其知识图谱。老文档若尚未生成，可在右侧一键生成。
        </p>
      </div>
    </div>

    <el-alert v-if="errorMsg" :title="errorMsg" type="error" show-icon :closable="false" />

    <el-card shadow="never" class="tool-card">
      <el-form :inline="true">
        <el-form-item label="协作小组">
          <el-select
            v-model="selectedGroupId"
            placeholder="选择协作小组"
            style="width: 280px"
            :loading="loading"
          >
            <el-option
              v-for="g in groupOptions"
              :key="g.groupId"
              :label="g.groupName"
              :value="g.groupId"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button :type="overviewMode ? 'primary' : 'default'" @click="selectOverview">
            分组总览
          </el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <div class="graph-body">
      <!-- 左：文档列表（按文件名） -->
      <el-card shadow="never" class="doc-card">
        <template #header>
          <span>文档（{{ docs.length }}）</span>
        </template>
        <div v-if="docs.length === 0 && !loading" class="empty">
          该小组暂无已处理完成（READY）的文档。
        </div>
        <ul class="doc-list">
          <li
            v-for="d in docs"
            :key="d.documentId"
            class="doc-item"
            :class="{ active: !overviewMode && selectedDocId === d.documentId }"
            @click="selectDoc(d)"
          >
            <div class="doc-meta">
              <span class="doc-name" :title="d.fileName">{{ d.fileName }}</span>
              <span class="muted">{{ d.nodeCount > 0 ? d.nodeCount + ' 节点' : '未生成' }}</span>
            </div>
            <el-button
              size="small"
              :type="d.nodeCount > 0 ? 'default' : 'primary'"
              :loading="generatingIds.includes(d.documentId)"
              :disabled="generatingIds.includes(d.documentId)"
              @click.stop="regenerate(d.documentId)"
            >
              {{ generatingIds.includes(d.documentId) ? '生成中...' : (d.nodeCount > 0 ? '重新生成' : '生成图谱') }}
            </el-button>
          </li>
        </ul>
      </el-card>

      <!-- 右：图谱 + 标题 -->
      <el-card shadow="never" class="chart-card">
        <template #header>
          <span v-if="overviewMode">分组总览 · 全部文档合并</span>
          <span v-else-if="selectedFileName">{{ selectedFileName }}</span>
          <span v-else-if="selectedDocId != null">文档 #{{ selectedDocId }}（尚未生成图谱）</span>
          <span v-else>未选择文档</span>
        </template>
        <div class="chart-wrap">
          <div
            ref="chartEl"
            class="chart"
            v-show="!graphEmpty && (overviewMode || selectedDocId != null)"
          ></div>
          <div
            v-if="graphEmpty && !overviewMode && selectedDocId != null && generatingIds.includes(selectedDocId ?? -1)"
            class="graph-empty"
          >
            <p>图谱生成中（调用大模型抽取，预计 1~2 分钟，完成后自动显示）...</p>
          </div>
          <div
            v-else-if="graphEmpty && !overviewMode && selectedDocId != null"
            class="graph-empty"
          >
            <p>
              该文档尚未生成知识图谱（可能是功能上线前就已处理完成的老文档）。<br />
              生成过程需调用大模型抽取，预计 1~2 分钟，点下方按钮触发。
            </p>
            <el-button
              type="primary"
              :loading="generatingIds.includes(selectedDocId ?? -1)"
              @click="generateGraph()"
            >
              生成图谱
            </el-button>
          </div>
          <div v-else-if="graphEmpty && overviewMode" class="graph-empty">
            <p>该分组暂无可展示的图谱数据。</p>
          </div>
          <div v-else-if="selectedDocId == null && !overviewMode" class="graph-empty">
            <p>请从左侧选择文档查看其知识图谱。</p>
          </div>
        </div>
      </el-card>
    </div>
  </div>
</template>

<style scoped>
.graph-page {
  padding: 8px 4px;
}
.page-header h2 {
  margin: 0 0 4px;
}
.subtitle {
  margin: 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.tool-card {
  margin-bottom: 12px;
}
.graph-body {
  display: flex;
  gap: 12px;
  align-items: stretch;
}
.doc-card {
  width: 320px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
}
.doc-list {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 560px;
  overflow-y: auto;
}
.doc-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 6px;
  cursor: pointer;
  border: 1px solid transparent;
}
.doc-item:hover {
  background: var(--el-fill-color-light);
}
.doc-item.active {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary-light-5);
}
.doc-meta {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.doc-name {
  font-size: 13px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 190px;
}
.muted {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.empty {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  line-height: 1.6;
  padding: 12px 4px;
}
.chart-card {
  flex: 1;
  display: flex;
  flex-direction: column;
}
.chart {
  width: 100%;
  height: 560px;
}
.chart-wrap {
  position: relative;
  width: 100%;
  height: 560px;
}
.graph-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  height: 560px;
  color: var(--el-text-color-secondary);
  font-size: 14px;
  text-align: center;
  padding: 0 24px;
}
.graph-empty .el-button {
  margin-top: 4px;
}
</style>
