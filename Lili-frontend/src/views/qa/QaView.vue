<script setup lang="ts">
import { ref, computed, watch, onMounted } from 'vue'
import { ElMessageBox } from 'element-plus'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import { fetchGroups } from '@/api/group'
import { extractApiError } from '@/api/http'
import {
  createQaSession,
  deleteQaSession,
  fetchQaSessionRecords,
  fetchQaSessions,
  renameQaSession,
  streamAskQuestion,
  type CitationItem,
  type EvidenceOverview,
  type QaRecordCitation,
  type QaRecordDetail,
  type QaSessionListItem,
} from '@/api/qa'
import type { DocumentItem } from '@/api/document'
import DocumentPreviewModal from '@/components/DocumentPreviewModal.vue'
import QaSidebar from './components/QaSidebar.vue'
import QaTranscript from './components/QaTranscript.vue'
import QaComposer from './components/QaComposer.vue'
import QaEmptyHero from './components/QaEmptyHero.vue'
import type { QaMessage } from '@/api/qa'
import { uploadChatMedia } from '@/api/assistant'
import type { ChatMediaItem } from '@/types/media'
import type { PendingMedia } from '@/composables/useChatMediaPicker'

const appStore = useAppStore()
const authStore = useAuthStore()

// ─────────────────────────────────────────────
// 会话状态（服务端为唯一事实来源，完全对齐 AI 助手模型）
// 注意：这里刻意使用组件级 ref，而不是模块级全局单例，
// 避免离开页面再回来时残留旧会话（此前"删除后重进仍在"的根因）。
// ─────────────────────────────────────────────
const sessions = ref<QaSessionListItem[]>([])
const activeSessionId = ref<number | null>(null)
const sessionsLoading = ref(false)
const sessionError = ref('')
const messages = ref<QaMessage[]>([])
const loadingHistory = ref(false)

// ── 知识库群组 ──
const groupsLoading = ref(false)
const selectedGroupId = ref<number | null>(appStore.currentGroupId)

const selectedGroupName = computed(() => {
  const g = appStore.visibleGroups.find((x) => x.groupId === selectedGroupId.value)
  return g?.groupName ?? ''
})

const hasGroup = computed(() => selectedGroupId.value !== null)

/** 侧边栏只展示当前所选知识库下的会话。 */
const visibleSessions = computed(() =>
  sessions.value.filter((s) => s.groupId === selectedGroupId.value),
)

// ── 提问/流式状态 ──
const asking = ref(false)
let streamAbort: AbortController | null = null

// ── 当前选中的对话模型（由 QaComposer 内的选择器同步上来）──
const selectedModel = ref('')

// ─────────────────────────────────────────────
// 工具函数
// ─────────────────────────────────────────────
function uid(): string {
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`
}

function timestampOf(value: string | null): number {
  if (!value) return Date.now()
  const time = Date.parse(value)
  return Number.isFinite(time) ? time : Date.now()
}

function mapCitation(citation: QaRecordCitation): CitationItem {
  return {
    documentId: citation.documentId,
    chunkId: citation.chunkId,
    chunkIndex: citation.chunkIndex,
    fileName: citation.fileName,
    score: citation.score ?? 0,
    snippet: citation.snippet,
  }
}

/** 把一条服务端问答记录展开成「用户提问 + 助手回答」两条消息。 */
function recordToMessages(record: QaRecordDetail): QaMessage[] {
  const createdAt = timestampOf(record.createdAt)
  return [
    {
      id: `r${record.id}-q`,
      role: 'user',
      content: record.question,
      createdAt,
    },
    {
      id: `r${record.id}-a`,
      role: 'assistant',
      content: record.answered ? record.answer ?? '' : record.reasonMessage ?? '',
      createdAt,
      pending: false,
      answered: record.answered,
      reasonCode: record.reasonCode,
      reasonMessage: record.reasonMessage,
      citations: (record.citations ?? []).map(mapCitation),
      evidenceOverview: record.evidenceOverview ?? null,
      recordId: record.id,
    },
  ]
}

// ─────────────────────────────────────────────
// 数据加载
// ─────────────────────────────────────────────
async function loadSessions(silent = false) {
  if (!authStore.accessToken) return
  if (!silent) sessionsLoading.value = true
  try {
    sessions.value = await fetchQaSessions()
    sessionError.value = ''
  } catch (err) {
    if (!silent) sessionError.value = extractApiError(err, '加载会话列表失败')
  } finally {
    sessionsLoading.value = false
  }
}

async function loadGroupsIfNeeded() {
  if (appStore.visibleGroups.length > 0) return
  groupsLoading.value = true
  try {
    const result = await fetchGroups()
    appStore.applyGroupQueryResult(result)
  } catch (err) {
    sessionError.value = extractApiError(err, '加载群组失败')
  } finally {
    groupsLoading.value = false
  }
}

async function loadSessionHistory(sessionId: number) {
  loadingHistory.value = true
  sessionError.value = ''
  try {
    const records = await fetchQaSessionRecords(sessionId)
    messages.value = records.flatMap(recordToMessages)
  } catch (err) {
    messages.value = []
    sessionError.value = extractApiError(err, '加载会话历史失败')
  } finally {
    loadingHistory.value = false
  }
}

// ─────────────────────────────────────────────
// 会话操作
// ─────────────────────────────────────────────
function pushSession(detail: {
  id: number
  title: string
  groupId: number
  lastMessageAt: string | null
}) {
  sessions.value.unshift({
    id: detail.id,
    title: detail.title,
    groupId: detail.groupId,
    lastMessageAt: detail.lastMessageAt,
  })
}

async function handleNewChat() {
  if (selectedGroupId.value === null) return
  try {
    const detail = await createQaSession(selectedGroupId.value)
    pushSession(detail)
    activeSessionId.value = detail.id
    messages.value = []
    sessionError.value = ''
  } catch (err) {
    sessionError.value = extractApiError(err, '创建会话失败')
  }
}

async function handleSelectSession(sessionId: number) {
  if (activeSessionId.value === sessionId) return
  if (asking.value) abortStream()
  activeSessionId.value = sessionId
  await loadSessionHistory(sessionId)
}

async function handleRenameSession(sessionId: number, title: string) {
  try {
    const detail = await renameQaSession(sessionId, title)
    const target = sessions.value.find((s) => s.id === sessionId)
    if (target) target.title = detail.title
  } catch (err) {
    sessionError.value = extractApiError(err, '重命名会话失败')
  }
}

async function handleDeleteSession(sessionId: number) {
  const target = sessions.value.find((s) => s.id === sessionId)
  if (!target) return
  try {
    await ElMessageBox.confirm(
      `确定删除会话「${target.title}」吗？该会话下的所有问答都会被清除。`,
      '删除会话',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await deleteQaSession(sessionId)
    sessions.value = sessions.value.filter((s) => s.id !== sessionId)
    if (activeSessionId.value === sessionId) {
      activeSessionId.value = null
      messages.value = []
    }
    sessionError.value = ''
  } catch (err) {
    sessionError.value = extractApiError(err, '删除会话失败')
  }
}

/** 提问前确保存在服务端会话；没有就新建一个。 */
async function ensureSession(): Promise<number | null> {
  if (activeSessionId.value !== null) return activeSessionId.value
  if (selectedGroupId.value === null) return null
  try {
    const detail = await createQaSession(selectedGroupId.value)
    pushSession(detail)
    activeSessionId.value = detail.id
    messages.value = []
    return detail.id
  } catch (err) {
    sessionError.value = extractApiError(err, '创建会话失败')
    return null
  }
}

function bumpSession(sessionId: number) {
  const idx = sessions.value.findIndex((s) => s.id === sessionId)
  if (idx < 0) return
  const [item] = sessions.value.splice(idx, 1)
  if (item) {
    item.lastMessageAt = new Date().toISOString()
    sessions.value.unshift(item)
  }
}

function abortStream() {
  streamAbort?.abort()
}

// ─────────────────────────────────────────────
// 提问（流式）
// ─────────────────────────────────────────────
async function handleAsk(payload: { text: string; media: PendingMedia[] }) {
  const text = payload.text.trim()
  if (!text || asking.value) return
  if (selectedGroupId.value === null) return
  if (!authStore.accessToken) return

  // 先上传媒体到对象存储，得到可随消息提交的代理 URL 与类型
  let mediaItems: ChatMediaItem[] = []
  if (payload.media.length > 0) {
    try {
      for (const m of payload.media) {
        const result = await uploadChatMedia(m.file)
        mediaItems.push({ kind: result.kind, url: result.url })
      }
    } catch (err) {
      console.error('Upload media failed:', extractApiError(err, '媒体上传失败'))
      return
    }
  }

  const sessionId = await ensureSession()
  if (sessionId === null) return

  messages.value.push({
    id: uid(),
    role: 'user',
    content: text,
    media: mediaItems.length > 0 ? mediaItems : undefined,
    createdAt: Date.now(),
  })
  messages.value.push({
    id: uid(),
    role: 'assistant',
    content: '',
    createdAt: Date.now(),
    pending: true,
    citations: [],
  })
  // 关键：push 之后必须取数组里的元素（Vue 的响应式 Proxy），
  // 直接改 push 前的原始对象不会触发视图更新，打字机效果会失效。
  const target = messages.value[messages.value.length - 1]!

  asking.value = true
  streamAbort = new AbortController()
  let streamed = ''
  let citationsReceived = false

  try {
    await streamAskQuestion(
      {
        groupId: selectedGroupId.value,
        question: text,
        sessionId,
        model: selectedModel.value || undefined,
        media: mediaItems.length > 0 ? mediaItems : undefined,
      },
      authStore.accessToken,
      {
        signal: streamAbort.signal,
        onToken(token: string) {
          streamed += token
          target.content = streamed
          target.pending = true
        },
        onCitations(citations: CitationItem[]) {
          citationsReceived = true
          target.content = streamed
          target.pending = false
          target.answered = citations.length > 0 || streamed.length > 0
          target.reasonCode = null
          target.reasonMessage = null
          target.citations = citations
        },
        onEvidenceOverview(overview: EvidenceOverview | null) {
          target.evidenceOverview = overview
        },
        onError(message: string) {
          target.content = streamed
          target.pending = false
          target.answered = false
          target.reasonCode = 'STREAM_ERROR'
          target.reasonMessage = message
        },
        onRecord(recordId: number) {
          target.recordId = recordId
        },
      },
    )

    // 流正常结束但没收到 citations 事件时的兜底
    if (!citationsReceived) {
      target.content = streamed
      target.pending = false
      target.answered = streamed.length > 0
      target.reasonCode = null
      target.reasonMessage = null
    }
  } catch (err) {
    target.pending = false
    if ((err as { name?: string })?.name === 'AbortError') {
      target.content = streamed ? `${streamed}\n\n_(已中断)_` : '_(已中断)_'
    } else {
      target.answered = false
      target.reasonCode = 'REQUEST_FAILED'
      target.reasonMessage = extractApiError(err, '请求失败，请稍后再试')
    }
  } finally {
    asking.value = false
    streamAbort = null
    bumpSession(sessionId)
    // 静默刷新列表，让后端的自动命名生效
    loadSessions(true)
  }
}

const composerRef = ref<InstanceType<typeof QaComposer> | null>(null)

function handleStarterPick(prompt: string) {
  composerRef.value?.setText(prompt)
}

// ─────────────────────────────────────────────
// 引用预览
// ─────────────────────────────────────────────
const previewVisible = ref(false)
const previewDocument = ref<DocumentItem | null>(null)

function extractExt(fileName: string): string | null {
  const idx = fileName.lastIndexOf('.')
  if (idx < 0) return null
  return fileName.slice(idx + 1).toLowerCase()
}

function openCitation(c: CitationItem) {
  if (c.documentId === null) return
  const groupId = selectedGroupId.value
  if (groupId === null) return
  previewDocument.value = {
    documentId: c.documentId,
    groupId,
    fileName: c.fileName,
    fileExt: extractExt(c.fileName),
    contentType: null,
    fileSize: 0,
    status: 'READY',
    failureReason: null,
    currentUserPermission: 'VIEW',
    permissionCount: 0,
    uploadedAt: '',
    uploaderUserId: null,
    uploaderDisplayName: null,
    uploaderUserCode: null,
    previewText: c.snippet,
  }
  previewVisible.value = true
}

// ─────────────────────────────────────────────
// 群组切换 / 初始化
// ─────────────────────────────────────────────
watch(selectedGroupId, (next) => {
  appStore.setCurrentGroupId(next)
  const active = sessions.value.find((s) => s.id === activeSessionId.value)
  // 当前会话不属于新选中的知识库 → 清空右侧，等用户选/新建
  if (!active || active.groupId !== next) {
    activeSessionId.value = null
    messages.value = []
  }
})

onMounted(async () => {
  await Promise.all([loadSessions(), loadGroupsIfNeeded()])

  if (
    selectedGroupId.value === null ||
    !appStore.visibleGroups.some((g) => g.groupId === selectedGroupId.value)
  ) {
    selectedGroupId.value = appStore.visibleGroups[0]?.groupId ?? null
  }

  const first = visibleSessions.value[0]
  if (first && activeSessionId.value === null) {
    activeSessionId.value = first.id
    await loadSessionHistory(first.id)
  }
})
</script>

<template>
  <div class="qa-page">
    <QaSidebar
      v-model:selected-group-id="selectedGroupId"
      :groups="appStore.visibleGroups"
      :groups-loading="groupsLoading"
      :loading="sessionsLoading"
      :error="sessionError"
      :sessions="visibleSessions"
      :active-session-id="activeSessionId"
      @new-chat="handleNewChat"
      @select-session="handleSelectSession"
      @rename-session="handleRenameSession"
      @delete-session="handleDeleteSession"
      @refresh="() => loadSessions()"
    />

    <main class="qa-page__main">
      <template v-if="activeSessionId !== null && messages.length > 0">
        <QaTranscript
          :messages="messages"
          :session-id="String(activeSessionId)"
          :group-name="selectedGroupName"
          @inspect-citation="openCitation"
        />
      </template>
      <template v-else-if="loadingHistory">
        <div class="qa-page__state">
          <span class="qa-page__spinner" />
          <span>正在加载会话历史…</span>
        </div>
      </template>
      <template v-else>
        <QaEmptyHero
          :group-name="selectedGroupName"
          :has-group="hasGroup"
          @pick="handleStarterPick"
        />
      </template>

      <QaComposer
        ref="composerRef"
        :disabled="!hasGroup"
        :loading="asking"
        :group-name="selectedGroupName"
        @submit="handleAsk"
        @update:model="(m: string) => (selectedModel = m)"
      />
    </main>

    <DocumentPreviewModal
      :visible="previewVisible"
      :document="previewDocument"
      @update:visible="(v: boolean) => (previewVisible = v)"
    />
  </div>
</template>

<style scoped>
.qa-page {
  display: flex;
  height: 100%;
  min-height: 600px;
  background: #fff;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-lg);
  overflow: hidden;
  box-shadow: 0 2px 10px rgba(0, 0, 0, 0.03);
  position: relative;
}

.qa-page__main {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  position: relative;
}

.qa-page__state {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--text-secondary);
  font-size: 0.9rem;
}

.qa-page__spinner {
  display: inline-block;
  width: 16px;
  height: 16px;
  border: 2px solid rgba(74, 144, 217, 0.2);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: qa-spin 0.8s linear infinite;
}

@keyframes qa-spin {
  to { transform: rotate(360deg); }
}

@media (max-width: 900px) {
  .qa-page {
    flex-direction: column;
    height: auto;
    min-height: 100vh;
    border-radius: 0;
  }
}
</style>
