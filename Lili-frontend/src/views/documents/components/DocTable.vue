<script setup lang="ts">
import type { DocumentItem } from '@/api/document'

const props = defineProps<{
  documents: DocumentItem[]
  documentsLoading: boolean
  documentsError: string
  downloadingId: number | null
  deletingId: number | null
  retryingId: number | null
  /** 是否处于公共文档区：权限固定为全员可见，隐藏单文档「权限」按钮且不显示「仅自己」 */
  isPublic?: boolean
}>()

const emit = defineEmits<{
  preview: [doc: DocumentItem]
  download: [doc: DocumentItem]
  retry: [doc: DocumentItem]
  remove: [doc: DocumentItem]
  permission: [doc: DocumentItem]
  graph: [doc: DocumentItem]
  reload: []
}>()

function formatFileSize(bytes: number): string {
  if (bytes === 0) return '--'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function formatTime(iso: string): string {
  if (!iso) return '--'
  const d = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function statusClass(status: string): string {
  return `doc-table__status doc-table__status--${status.toLowerCase()}`
}

function statusLabel(status: string): string {
  const map: Record<string, string> = {
    PENDING: '待处理',
    UPLOADED: '已上传',
    PROCESSING: '处理中',
    PARSING: '解析中',
    CHUNKING: '切片中',
    VECTORIZING: '向量化中',
    READY: '就绪',
    FAILED: '失败',
  }
  return map[status] ?? status
}

/** 是否处于"处理中"家族（含细分阶段），此期间禁止下载 */
function isProcessing(status: string): boolean {
  return ['PROCESSING', 'PARSING', 'CHUNKING', 'VECTORIZING'].includes(status)
}

function uploaderName(doc: DocumentItem): string {
  return doc.uploaderDisplayName ?? doc.uploaderUserCode ?? '未知用户'
}

/** 当前用户对该文档是否具备 MANAGE 权限（可删除 / 重试 / 管理授权） */
function canManage(doc: DocumentItem): boolean {
  return doc.currentUserPermission === 'MANAGE'
}

/** 可见范围文案：
 * - 公共文档区：权限固定为全员可见，统一显示「公共」
 * - 普通群组：仅授权给所有者时显示「仅自己」，否则显示已授权人数 */
function visibilityLabel(doc: DocumentItem): string {
  if (props.isPublic) return '公共'
  const count = doc.permissionCount ?? 1
  return count <= 1 ? '仅自己' : `${count} 人可见`
}
</script>

<template>
  <div class="doc-table-card">
    <!-- Top header with count chip -->
    <header class="doc-table-card__head">
      <div class="doc-table-card__title-row">
        <span class="doc-table-card__eyebrow">Inventory</span>
        <h3 class="doc-table-card__title">
          当前筛选命中
          <span class="doc-table-card__count">共 {{ documents.length }} 个文件</span>
        </h3>
      </div>
    </header>

    <!-- Inline notice strips -->
    <div v-if="documentsLoading" class="doc-table-card__notice">
      <div class="doc-table-card__spinner" />
      <span>刷新中...</span>
    </div>
    <div v-if="documentsError" class="doc-table-card__notice doc-table-card__notice--error">
      <span>{{ documentsError }}</span>
      <button class="doc-table-card__retry-sm" @click="emit('reload')">重试</button>
    </div>

    <div class="doc-table-card__scroll">
      <table class="doc-table">
        <thead>
          <tr>
            <th class="doc-table__col-name">文件名</th>
            <th class="doc-table__col-size">大小</th>
            <th class="doc-table__col-status">状态</th>
            <th class="doc-table__col-uploader">上传者</th>
            <th class="doc-table__col-time">上传时间</th>
            <th class="doc-table__col-visibility">可见范围</th>
            <th class="doc-table__col-actions">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="doc in documents" :key="doc.documentId">
            <td class="doc-table__col-name">
              <div class="doc-table__file">
                <div class="doc-table__file-icon">
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="none">
                    <path
                      d="M14 2H7C5.89543 2 5 2.89543 5 4V20C5 21.1046 5.89543 22 7 22H17C18.1046 22 19 21.1046 19 20V7L14 2Z"
                      stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                    <path d="M14 2V7H19" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                  </svg>
                </div>
                <span class="doc-table__name" :title="doc.fileName">{{ doc.fileName }}</span>
                <span v-if="doc.fileExt" class="doc-table__ext">{{ doc.fileExt.toUpperCase() }}</span>
              </div>
            </td>
            <td class="doc-table__col-size">{{ formatFileSize(doc.fileSize) }}</td>
            <td class="doc-table__col-status">
              <span :class="statusClass(doc.status)">
                {{ statusLabel(doc.status) }}
              </span>
              <span
                v-if="doc.status === 'FAILED' && doc.failureReason"
                class="doc-table__failure-hint"
                :title="doc.failureReason"
              >
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                  <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="1.5" />
                  <path d="M12 8V12M12 16H12.01" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                </svg>
              </span>
            </td>
            <td class="doc-table__col-uploader">{{ uploaderName(doc) }}</td>
            <td class="doc-table__col-time">{{ formatTime(doc.uploadedAt) }}</td>
            <td class="doc-table__col-visibility">
              <span
                v-if="isPublic"
                class="doc-table__visibility doc-table__visibility--public"
                title="公共文档区：全员可见"
              >
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                  <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="1.5" />
                  <path d="M3 12H21" stroke="currentColor" stroke-width="1.5" />
                  <path
                    d="M12 3C14.5 5.5 14.5 18.5 12 21C9.5 18.5 9.5 5.5 12 3Z"
                    stroke="currentColor" stroke-width="1.5" />
                </svg>
                公共
              </span>
              <span
                v-else
                class="doc-table__visibility"
                :class="{ 'doc-table__visibility--clickable': true }"
                title="点击查看 / 管理权限"
                @click="emit('permission', doc)"
              >
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                  <path
                    d="M2.5 12C2.5 12 5.5 5.5 12 5.5C18.5 5.5 21.5 12 21.5 12C21.5 12 18.5 18.5 12 18.5C5.5 18.5 2.5 12 2.5 12Z"
                    stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                  <circle cx="12" cy="12" r="3" stroke="currentColor" stroke-width="1.5" />
                </svg>
                {{ visibilityLabel(doc) }}
              </span>
            </td>
            <td class="doc-table__col-actions">
              <div class="doc-table__btns">
                <button
                  class="doc-table__btn"
                  title="预览"
                  :disabled="doc.status !== 'READY'"
                  @click="emit('preview', doc)"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                    <path d="M2 12C2 12 5.5 6 12 6C18.5 6 22 12 22 12C22 12 18.5 18 12 18C5.5 18 2 12 2 12Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round"/>
                    <circle cx="12" cy="12" r="3" stroke="currentColor" stroke-width="1.5"/>
                  </svg>
                  预览
                </button>
                <button
                  class="doc-table__btn"
                  title="下载"
                  :disabled="downloadingId === doc.documentId || isProcessing(doc.status)"
                  @click="emit('download', doc)"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                    <path d="M21 15V19C21 20.1046 20.1046 21 19 21H5C3.89543 21 3 20.1046 3 19V15" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                    <path d="M7 10L12 15L17 10" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                    <path d="M12 15V3" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  {{ downloadingId === doc.documentId ? '下载中…' : '下载' }}
                </button>
                <button
                  v-if="canManage(doc) && doc.status === 'FAILED'"
                  class="doc-table__btn doc-table__btn--warn"
                  title="重新处理"
                  :disabled="retryingId === doc.documentId"
                  @click="emit('retry', doc)"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                    <path d="M1 4V10H7" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                    <path d="M3.51 15C4.15839 16.8403 5.35353 18.4372 6.93291 19.5426C8.51229 20.648 10.3918 21.205 13.2879 21.0962C15.1841 20.9874 17.0069 20.2237 18.461 18.9168C19.9151 17.6099 20.92 15.8342 21.3028 13.8824C21.6856 11.9306 21.4257 9.90727 20.5628 8.11999C19.6999 6.33271 18.2807 4.87612 16.5165 3.96745C14.7523 3.05878 12.7396 2.74847 10.782 3.08375C8.82438 3.41903 7.02855 4.38069 5.67 5.82L1 10" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  {{ retryingId === doc.documentId ? '重试中…' : '重试' }}
                </button>
                <button
                  v-if="canManage(doc)"
                  class="doc-table__btn doc-table__btn--danger"
                  title="删除"
                  :disabled="deletingId === doc.documentId"
                  @click="emit('remove', doc)"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                    <path d="M3 6H5H21" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                    <path d="M8 6V4C8 3.46957 8.21071 2.96086 8.58579 2.58579C8.96086 2.21071 9.46957 2 10 2H14C14.5304 2 15.0391 2.21071 15.4142 2.58579C15.7893 2.96086 16 3.46957 16 4V6M19 6V20C19 20.5304 18.7893 21.0391 18.4142 21.4142C18.0391 21.7893 17.5304 22 17 22H7C6.46957 22 5.96086 21.7893 5.58579 21.4142C5.21071 21.0391 5 20.5304 5 20V6H19Z" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  {{ deletingId === doc.documentId ? '删除中…' : '删除' }}
                </button>
                <button
                  v-if="!isPublic"
                  class="doc-table__btn doc-table__btn--perm"
                  title="权限管理"
                  @click="emit('permission', doc)"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                    <path
                      d="M12 2L4 5V11C4 16 7.5 20 12 22C16.5 20 20 16 20 11V5L12 2Z"
                      stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                    <path d="M9 11.5L11 13.5L15 9.5" stroke="currentColor" stroke-width="1.5"
                      stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                  权限
                </button>
                <button
                  class="doc-table__btn doc-table__btn--graph"
                  title="生成 / 查看知识图谱"
                  :disabled="doc.status !== 'READY'"
                  @click="emit('graph', doc)"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
                    <circle cx="6" cy="6" r="2.4" stroke="currentColor" stroke-width="1.5" />
                    <circle cx="18" cy="7" r="2.4" stroke="currentColor" stroke-width="1.5" />
                    <circle cx="12" cy="18" r="2.4" stroke="currentColor" stroke-width="1.5" />
                    <path d="M8 7L16 7M7.5 8L11 16M16.5 9L13 16" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                  </svg>
                  图谱
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </div>
</template>

<style scoped>
.doc-table-card {
  background: var(--surface-white);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-lg);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.02);
  overflow: hidden;
}

.doc-table-card__head {
  padding: 18px 24px 14px;
  border-bottom: 1px solid var(--border-subtle);
}

.doc-table-card__title-row {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.doc-table-card__eyebrow {
  font-family: 'Poppins', sans-serif;
  font-size: 0.7rem;
  font-weight: 600;
  letter-spacing: 0.16em;
  text-transform: uppercase;
  color: var(--brand-primary);
}

.doc-table-card__title {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin: 0;
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-size: 1.05rem;
  font-weight: 700;
  color: var(--text-primary);
  letter-spacing: -0.01em;
}

.doc-table-card__count {
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.78rem;
  font-weight: 500;
  color: var(--text-muted);
  letter-spacing: 0;
}

.doc-table-card__notice {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 24px;
  font-size: 0.82rem;
  color: var(--text-muted);
  background: var(--surface-subtle);
  border-bottom: 1px solid var(--border-subtle);
}

.doc-table-card__notice--error {
  color: var(--el-color-danger);
  justify-content: space-between;
}

.doc-table-card__spinner {
  width: 14px;
  height: 14px;
  border: 2px solid var(--surface-muted);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.doc-table-card__retry-sm {
  padding: 3px 12px;
  font-family: inherit;
  font-size: 0.75rem;
  font-weight: 600;
  color: var(--el-color-danger);
  background: transparent;
  border: 1px solid currentColor;
  border-radius: 4px;
  cursor: pointer;
  transition: background 0.15s ease;
}

.doc-table-card__retry-sm:hover {
  background: rgba(239, 68, 68, 0.06);
}

.doc-table-card__scroll {
  overflow-x: auto;
}

.doc-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.86rem;
  min-width: 780px;
}

.doc-table th {
  text-align: left;
  padding: 13px 20px;
  font-family: 'Poppins', sans-serif;
  font-size: 0.7rem;
  font-weight: 700;
  color: var(--text-muted);
  text-transform: uppercase;
  letter-spacing: 0.12em;
  background: var(--surface-subtle);
  border-bottom: 1px solid var(--border-default);
  white-space: nowrap;
}

.doc-table td {
  padding: 13px 20px;
  border-bottom: 1px solid var(--border-subtle);
  color: var(--text-primary);
  vertical-align: middle;
}

.doc-table tbody tr {
  transition: background 0.15s ease;
}

.doc-table tbody tr:last-child td {
  border-bottom: none;
}

.doc-table tbody tr:hover {
  background: var(--surface-subtle);
}

.doc-table__col-name { min-width: 240px; }
.doc-table__col-size { width: 80px; white-space: nowrap; font-family: 'JetBrains Mono', monospace; font-size: 0.82rem; color: var(--text-secondary); }
.doc-table__col-status { width: 130px; }
.doc-table__col-uploader { width: 110px; color: var(--text-secondary); }
.doc-table__col-time { width: 160px; white-space: nowrap; font-family: 'JetBrains Mono', monospace; font-size: 0.82rem; color: var(--text-secondary); }
.doc-table__col-visibility { width: 120px; white-space: nowrap; color: var(--text-secondary); }
.doc-table__col-actions { width: 200px; }

.doc-table__visibility {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 0.78rem;
  color: var(--text-secondary);
}

.doc-table__visibility svg {
  color: var(--brand-primary);
  flex-shrink: 0;
}

.doc-table__visibility--clickable {
  cursor: pointer;
  border-radius: 4px;
  padding: 2px 4px;
  margin: -2px -4px;
  transition: background 0.15s ease;
}

.doc-table__visibility--clickable:hover {
  background: rgba(15, 118, 110, 0.08);
}

.doc-table__visibility--public {
  color: #059669;
  font-weight: 600;
}

.doc-table__visibility--public svg {
  color: #059669;
}

.doc-table__file {
  display: flex;
  align-items: center;
  gap: 10px;
}

.doc-table__file-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: var(--surface-accent);
  color: var(--brand-primary);
  flex-shrink: 0;
}

.doc-table__name {
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 260px;
}

.doc-table__ext {
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.66rem;
  font-weight: 700;
  letter-spacing: 0.06em;
  color: var(--brand-primary);
  background: var(--surface-accent);
  padding: 2px 6px;
  border-radius: 4px;
  flex-shrink: 0;
}

/* Status pills */
.doc-table__status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 10px;
  border-radius: 100px;
  font-size: 0.74rem;
  font-weight: 600;
  white-space: nowrap;
  letter-spacing: 0.01em;
}

.doc-table__status::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}

.doc-table__status--ready {
  color: #059669;
  background: rgba(16, 185, 129, 0.1);
}

.doc-table__status--processing {
  color: #b45309;
  background: rgba(245, 158, 11, 0.12);
  animation: status-pulse 1.8s ease-in-out infinite;
}

@keyframes status-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.6; }
}

.doc-table__status--failed {
  color: #dc2626;
  background: rgba(239, 68, 68, 0.1);
}

.doc-table__status--parsing,
.doc-table__status--chunking,
.doc-table__status--vectorizing {
  animation: status-pulse 1.8s ease-in-out infinite;
}

.doc-table__status--parsing {
  color: #1d4ed8;
  background: rgba(59, 130, 246, 0.12);
}

.doc-table__status--chunking {
  color: #7c3aed;
  background: rgba(139, 92, 246, 0.12);
}

.doc-table__status--vectorizing {
  color: #b45309;
  background: rgba(245, 158, 11, 0.12);
}

.doc-table__status--pending,
.doc-table__status--uploaded {
  color: #64748b;
  background: rgba(148, 163, 184, 0.12);
}

.doc-table__failure-hint {
  display: inline-flex;
  align-items: center;
  margin-left: 6px;
  color: #dc2626;
  cursor: help;
  vertical-align: middle;
}

/* Action buttons */
.doc-table__btns {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.doc-table__btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 12px;
  font-family: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  letter-spacing: 0.01em;
  color: var(--brand-primary);
  background: transparent;
  border: 1px solid rgba(74, 144, 217, 0.22);
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.15s ease;
  white-space: nowrap;
}

.doc-table__btn:hover:not(:disabled) {
  background: var(--surface-accent);
  border-color: var(--brand-primary);
}

.doc-table__btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.doc-table__btn--warn {
  color: #b45309;
  border-color: rgba(245, 158, 11, 0.25);
}

.doc-table__btn--warn:hover:not(:disabled) {
  background: rgba(245, 158, 11, 0.08);
  border-color: #f59e0b;
}

.doc-table__btn--danger {
  color: var(--el-color-danger);
  border-color: rgba(239, 68, 68, 0.22);
}

.doc-table__btn--danger:hover:not(:disabled) {
  background: rgba(239, 68, 68, 0.06);
  border-color: var(--el-color-danger);
}

.doc-table__btn--perm {
  color: #0f766e;
  border-color: rgba(15, 118, 110, 0.22);
}

.doc-table__btn--perm:hover:not(:disabled) {
  background: rgba(15, 118, 110, 0.07);
  border-color: #0f766e;
}

.doc-table__btn--graph {
  color: #6d28d9;
  border-color: rgba(109, 40, 217, 0.22);
}

.doc-table__btn--graph:hover:not(:disabled) {
  background: rgba(109, 40, 217, 0.07);
  border-color: #6d28d9;
}
</style>
