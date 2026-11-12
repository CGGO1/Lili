<script setup lang="ts">
import { ref, nextTick, watch, computed, reactive } from 'vue'
import { uploadDocument, grantDocumentPermissionsBatch } from '@/api/document'
import { extractApiError } from '@/api/http'
import { useChunkedUpload } from '../composables/useChunkedUpload'

const props = defineProps<{
  visible: boolean
  groupId: number | null
  groups: { groupId: number; groupName: string; role?: string; isPublic?: boolean }[]
}>()

const emit = defineEmits<{
  'update:visible': [val: boolean]
  uploaded: [groupId: number | null]
}>()

const file = ref<File | null>(null)
const progress = ref(0)
const loading = ref(false)
const errorMsg = ref('')
const success = ref(false)
const fileInputRef = ref<HTMLInputElement | null>(null)
const dragging = ref(false)

// 选中的目标群组（默认取父组件当前选中群组）
const selectedGroupId = ref<number | null>(props.groupId)
// 文件默认权限：SELF=仅自己可见；ADMINS=群组管理员可见；ALL=群组所有人可见
const defaultPermission = ref<'SELF' | 'ADMINS' | 'ALL'>('SELF')

// 与后端 DocumentUploadService.SUPPORTED_EXTENSIONS 保持一致
// 借鉴 ragent 的上传格式白名单：补齐 .doc（旧版 Word）与 .svg（矢量图，可当文本入库）
const allowedExts = [
  '.txt', '.md', '.markdown', '.pdf', '.doc', '.docx',
  '.csv', '.tsv', '.json', '.xml', '.html', '.htm', '.log',
  '.yaml', '.yml', '.toml', '.properties', '.conf', '.config', '.ini', '.cfg',
  '.sql', '.css', '.scss', '.less',
  '.js', '.jsx', '.mjs', '.cjs', '.ts', '.tsx', '.java', '.kt', '.kts',
  '.py', '.rb', '.php', '.go', '.rs', '.c', '.cpp', '.cc', '.h', '.hpp',
  '.cs', '.sh', '.bash', '.zsh', '.bat', '.cmd', '.ps1', '.pl', '.pm',
  '.swift', '.r', '.m', '.mm', '.vue', '.svelte', '.dart', '.scala', '.groovy',
  '.xlsx', '.xls', '.pptx', '.svg',
]
const MAX_FILE_SIZE = 256 * 1024 * 1024
const CHUNKED_THRESHOLD = 10 * 1024 * 1024

const chunked = reactive(useChunkedUpload())

const isUploading = computed(() => loading.value || chunked.isUploading)
const displayProgress = computed(() =>
  chunked.isUploading ? chunked.progress : progress.value,
)
const displayError = computed(() => errorMsg.value || chunked.error)
const isChunkedActive = computed(() => chunked.isUploading)
const canStart = computed(() => !!file.value && selectedGroupId.value !== null && !isUploading.value)

const permissionOptions = [
  { value: 'SELF', title: '仅自己可见', desc: '只有你能看到该文档' },
  { value: 'ADMINS', title: '群组管理员可见', desc: '群组所有者与管理员可查看' },
  { value: 'ALL', title: '群组所有人可见', desc: '群组内全部成员可查看' },
] as const

function groupOptionLabel(g: { groupName: string; role?: string; isPublic?: boolean }): string {
  if (g.isPublic) return `${g.groupName}（公共，仅管理员可上传）`
  const r = g.role === 'OWNER' ? '所有者' : g.role === 'ADMIN' ? '管理员' : '成员'
  return `${g.groupName} (${r})`
}

function resetState() {
  file.value = null
  progress.value = 0
  loading.value = false
  errorMsg.value = ''
  success.value = false
  dragging.value = false
  selectedGroupId.value = props.groupId
  defaultPermission.value = 'SELF'
  chunked.reset()
}

watch(
  () => props.visible,
  (val) => {
    if (val) {
      resetState()
      // 不在打开时自动弹出文件选择框，由用户点击拖拽区自行选择
    }
  },
)

function validateFile(f: File): string | null {
  const ext = '.' + f.name.split('.').pop()?.toLowerCase()
  if (!allowedExts.includes(ext)) {
    return '不支持的文件类型（支持 文本 / 代码 / 配置 / PDF / Word / Excel / PPT 等）'
  }
  if (f.size > MAX_FILE_SIZE) {
    return `文件大小不能超过 ${formatSize(MAX_FILE_SIZE)}`
  }
  return null
}

function onFilePicked(e: Event) {
  const input = e.target as HTMLInputElement
  const f = input.files?.[0]
  if (!f) {
    file.value = null
    return
  }
  const err = validateFile(f)
  if (err) {
    errorMsg.value = err
    file.value = null
    return
  }
  errorMsg.value = ''
  file.value = f
}

function onDrop(e: DragEvent) {
  e.preventDefault()
  dragging.value = false
  const f = e.dataTransfer?.files?.[0]
  if (!f) return
  const err = validateFile(f)
  if (err) {
    errorMsg.value = err
    file.value = null
    return
  }
  errorMsg.value = ''
  file.value = f
}

function onDragOver(e: DragEvent) {
  e.preventDefault()
  dragging.value = true
}

function onDragLeave() {
  dragging.value = false
}

async function handleUpload() {
  if (!file.value || selectedGroupId.value === null) return

  loading.value = true
  errorMsg.value = ''
  progress.value = 0
  try {
    let docId: number
    if (file.value.size > CHUNKED_THRESHOLD) {
      docId = await chunked.uploadFile(file.value, selectedGroupId.value)
    } else {
      docId = await uploadDocument({
        groupId: selectedGroupId.value,
        file: file.value,
        onProgress: (loaded, total) => {
          if (total) {
            progress.value = Math.round((loaded / total) * 100)
          }
        },
      })
    }

    // 应用「文件默认权限」
    if (defaultPermission.value === 'ADMINS') {
      // 群组管理员（OWNER + ADMIN）可见
      await grantDocumentPermissionsBatch(docId, 'VIEW', [], 'ADMINS')
    } else if (defaultPermission.value === 'ALL') {
      // 群组内全部成员可见
      await grantDocumentPermissionsBatch(docId, 'VIEW', [])
    }
    // SELF：仅所有者可见，无需额外授权

    success.value = true
    file.value = null
    setTimeout(() => {
      emit('uploaded', selectedGroupId.value)
      emit('update:visible', false)
    }, 800)
  } catch (err) {
    if (!chunked.error) {
      errorMsg.value = extractApiError(err, '上传文件失败')
    }
  } finally {
    loading.value = false
  }
}

async function retryUpload() {
  errorMsg.value = ''
  await handleUpload()
}

function close() {
  if (isUploading.value) return
  emit('update:visible', false)
}

function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
</script>

<template>
  <el-dialog
    :model-value="visible"
    :close-on-click-modal="false"
    :close-on-press-escape="!isUploading"
    :show-close="!isUploading"
    width="480px"
    top="11vh"
    @update:model-value="(val: boolean) => { if (!val) close() }"
  >
    <template #header>
      <div class="upload-dialog__header">
        <span class="upload-dialog__eyebrow">Upload</span>
        <h2 class="upload-dialog__title">添加新文档</h2>
      </div>
    </template>

    <div class="upload-dialog">
      <!-- 所属群组 -->
      <div class="upload-dialog__field">
        <label class="upload-dialog__label">所属群组</label>
        <el-select
          v-model="selectedGroupId"
          placeholder="选择上传到的群组"
          class="upload-dialog__select"
          :disabled="isUploading"
          size="large"
        >
          <el-option
            v-for="g in groups"
            :key="g.groupId"
            :label="groupOptionLabel(g)"
            :value="g.groupId"
          />
        </el-select>
      </div>

      <!-- 文件默认权限 -->
      <div class="upload-dialog__field">
        <label class="upload-dialog__label">文件默认权限</label>
        <div class="upload-dialog__perms">
          <button
            v-for="opt in permissionOptions"
            :key="opt.value"
            type="button"
            class="upload-dialog__perm"
            :class="{ 'is-active': defaultPermission === opt.value }"
            :disabled="isUploading"
            @click="defaultPermission = opt.value"
          >
            <span class="upload-dialog__perm-title">{{ opt.title }}</span>
            <span class="upload-dialog__perm-desc">{{ opt.desc }}</span>
          </button>
        </div>
      </div>

      <!-- Drop zone -->
      <div
        v-if="!success"
        class="upload-dialog__zone"
        :class="{ 'is-dragging': dragging, 'is-filled': !!file }"
        @click="fileInputRef?.click()"
        @drop="onDrop"
        @dragover="onDragOver"
        @dragleave="onDragLeave"
      >
        <template v-if="!file">
          <div class="upload-dialog__zone-icon">
            <svg width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
              <polyline points="17 8 12 3 7 8" />
              <line x1="12" y1="3" x2="12" y2="15" />
            </svg>
          </div>
          <p class="upload-dialog__zone-text">
            <strong>点击选择文件</strong>
            <span>或将文件拖拽到此处</span>
          </p>
          <p class="upload-dialog__zone-hint">支持 文本 · 代码 · 配置 · PDF · Word · Excel · CSV · PPT · SVG，最大 256 MB</p>
        </template>
        <template v-else>
          <div class="upload-dialog__file-icon">
            <svg width="26" height="26" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
              <polyline points="14 2 14 8 20 8" />
            </svg>
          </div>
          <p class="upload-dialog__file-name">{{ file.name }}</p>
          <p class="upload-dialog__file-size">{{ formatSize(file.size) }}</p>
          <button
            class="upload-dialog__file-change"
            type="button"
            @click.stop="fileInputRef?.click()"
          >
            更换文件
          </button>
        </template>
      </div>

        <input
          ref="fileInputRef"
          type="file"
          accept=".pdf,.md,.markdown,.doc,.docx,.txt,.xlsx,.xls,.csv,.svg"
          class="upload-dialog__file-input"
          @change="onFilePicked"
        />

      <!-- Progress -->
      <div v-if="isUploading || success" class="upload-dialog__progress">
        <div v-if="isChunkedActive && chunked.stage" class="upload-dialog__stage">
          <span v-if="chunked.stage === 'hashing'">{{ chunked.hashingProgress || '正在计算文件指纹...' }}</span>
          <span v-else-if="chunked.stage === 'init'">正在初始化上传...</span>
          <span v-else-if="chunked.stage === 'uploading'">
            分片上传中 {{ chunked.chunkProgress.uploaded }}/{{ chunked.chunkProgress.total }}
          </span>
          <span v-else-if="chunked.stage === 'completing'">正在合并文件...</span>
        </div>
        <div class="upload-dialog__progress-row">
          <div class="upload-dialog__progress-track">
            <div
              class="upload-dialog__progress-fill"
              :class="{ 'is-done': success }"
              :style="{ width: displayProgress + '%' }"
            />
          </div>
          <span class="upload-dialog__progress-text">
            {{ success ? '上传成功' : `${displayProgress}%` }}
          </span>
        </div>
      </div>

      <!-- Error with retry -->
      <div v-if="displayError" class="upload-dialog__error">
        <div class="upload-dialog__error-icon">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="10" />
            <line x1="12" y1="8" x2="12" y2="12" />
            <line x1="12" y1="16" x2="12.01" y2="16" />
          </svg>
        </div>
        <span class="upload-dialog__error-text">{{ displayError }}</span>
        <button
          v-if="file && !isUploading"
          class="upload-dialog__error-retry"
          type="button"
          @click="retryUpload"
        >
          重试
        </button>
      </div>

      <!-- Actions -->
      <div class="upload-dialog__actions">
        <button
          v-if="!success"
          class="upload-dialog__btn upload-dialog__btn--primary"
          :disabled="!canStart"
          @click="handleUpload"
        >
          <span v-if="!isUploading">开始上传</span>
          <span v-else>上传中...</span>
        </button>
        <button
          v-if="isChunkedActive && !success"
          class="upload-dialog__btn upload-dialog__btn--ghost"
          @click="chunked.cancel()"
        >
          取消上传
        </button>
        <button
          v-if="!isChunkedActive || success"
          class="upload-dialog__btn upload-dialog__btn--ghost"
          :disabled="isUploading"
          @click="close"
        >
          {{ success ? '关闭' : '取消' }}
        </button>
      </div>
    </div>
  </el-dialog>
</template>

<style scoped>
.upload-dialog__header {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.upload-dialog__eyebrow {
  font-family: 'Poppins', sans-serif;
  font-size: 0.7rem;
  font-weight: 600;
  letter-spacing: 0.16em;
  text-transform: uppercase;
  color: var(--brand-primary);
}

.upload-dialog__title {
  margin: 0;
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-size: 1.2rem;
  font-weight: 700;
  color: var(--text-primary);
}

.upload-dialog {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* Fields (group + permission) */
.upload-dialog__field {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.upload-dialog__label {
  font-size: 0.82rem;
  font-weight: 600;
  color: var(--text-secondary);
}

.upload-dialog__select {
  width: 100%;
}

.upload-dialog__perms {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}

.upload-dialog__perm {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  text-align: left;
  background: var(--surface-subtle);
  border: 1.5px solid var(--border-default);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: all 0.18s ease;
  font-family: inherit;
}

.upload-dialog__perm:hover:not(:disabled) {
  border-color: var(--brand-primary);
}

.upload-dialog__perm.is-active {
  background: rgba(74, 144, 217, 0.08);
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(74, 144, 217, 0.12);
}

.upload-dialog__perm:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.upload-dialog__perm-title {
  font-size: 0.85rem;
  font-weight: 600;
  color: var(--text-primary);
}

.upload-dialog__perm-desc {
  font-size: 0.72rem;
  line-height: 1.35;
  color: var(--text-muted);
}

/* Drop zone */
.upload-dialog__zone {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 36px 20px;
  border: 2px dashed var(--border-default);
  border-radius: var(--radius-md);
  background: var(--surface-subtle);
  cursor: pointer;
  color: var(--text-muted);
  transition: all 0.2s ease;
}

.upload-dialog__zone:hover,
.upload-dialog__zone.is-dragging {
  border-color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.04);
  color: var(--brand-primary);
}

.upload-dialog__zone.is-filled {
  border-style: solid;
  border-color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.04);
  color: var(--text-primary);
}

.upload-dialog__zone-icon,
.upload-dialog__file-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 56px;
  height: 56px;
  border-radius: 50%;
  background: rgba(74, 144, 217, 0.1);
  color: var(--brand-primary);
}

.upload-dialog__zone-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  align-items: center;
  margin: 0;
  font-size: 0.9rem;
  color: var(--text-primary);
  text-align: center;
}

.upload-dialog__zone-text strong {
  font-weight: 600;
  color: var(--brand-primary);
}

.upload-dialog__zone-text span {
  color: var(--text-muted);
  font-size: 0.82rem;
}

.upload-dialog__zone-hint {
  margin: 0;
  font-size: 0.75rem;
  color: var(--text-muted);
  letter-spacing: 0.02em;
}

.upload-dialog__file-name {
  margin: 4px 0 0;
  font-size: 0.95rem;
  font-weight: 600;
  color: var(--text-primary);
  word-break: break-all;
  text-align: center;
  max-width: 340px;
}

.upload-dialog__file-size {
  margin: 0;
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.78rem;
  color: var(--text-muted);
}

.upload-dialog__file-change {
  margin-top: 6px;
  padding: 4px 14px;
  font-family: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--brand-primary);
  background: #fff;
  border: 1px solid rgba(74, 144, 217, 0.3);
  border-radius: 100px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.upload-dialog__file-change:hover {
  background: var(--surface-accent);
  border-color: var(--brand-primary);
}

.upload-dialog__file-input {
  display: none;
}

/* Progress */
.upload-dialog__progress {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.upload-dialog__stage {
  font-size: 0.8rem;
  color: var(--brand-primary);
  font-weight: 600;
  text-align: center;
  padding: 4px 0;
}

.upload-dialog__progress-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.upload-dialog__progress-track {
  flex: 1;
  height: 6px;
  background: var(--surface-muted);
  border-radius: 3px;
  overflow: hidden;
}

.upload-dialog__progress-fill {
  height: 100%;
  background: linear-gradient(90deg, var(--brand-primary), var(--brand-accent));
  border-radius: 3px;
  transition: width 0.3s ease;
}

.upload-dialog__progress-fill.is-done {
  background: var(--el-color-success);
}

.upload-dialog__progress-text {
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.82rem;
  font-weight: 600;
  color: var(--text-secondary);
  min-width: 60px;
  text-align: right;
}

/* Error with retry */
.upload-dialog__error {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  background: rgba(239, 68, 68, 0.06);
  border: 1px solid rgba(239, 68, 68, 0.15);
  border-radius: var(--radius-sm);
}

.upload-dialog__error-icon {
  display: flex;
  color: #dc2626;
  flex-shrink: 0;
}

.upload-dialog__error-text {
  flex: 1;
  font-size: 0.82rem;
  color: #b91c1c;
  line-height: 1.4;
}

.upload-dialog__error-retry {
  flex-shrink: 0;
  padding: 4px 12px;
  font-family: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  color: #dc2626;
  background: #fff;
  border: 1px solid rgba(239, 68, 68, 0.3);
  border-radius: 100px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.upload-dialog__error-retry:hover {
  background: rgba(239, 68, 68, 0.08);
  border-color: #dc2626;
}

/* Action buttons */
.upload-dialog__actions {
  display: flex;
  gap: 10px;
  justify-content: flex-end;
  margin-top: 4px;
}

.upload-dialog__btn {
  padding: 9px 22px;
  font-family: inherit;
  font-size: 0.88rem;
  font-weight: 600;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: all 0.2s ease;
}

.upload-dialog__btn--primary {
  color: #fff;
  background: linear-gradient(135deg, var(--brand-primary), var(--brand-primary-dark));
  box-shadow: 0 4px 14px rgba(74, 144, 217, 0.25);
}

.upload-dialog__btn--primary:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 8px 20px rgba(74, 144, 217, 0.35);
}

.upload-dialog__btn--primary:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.upload-dialog__btn--ghost {
  color: var(--text-secondary);
  background: var(--surface-muted);
}

.upload-dialog__btn--ghost:hover:not(:disabled) {
  background: var(--border-default);
  color: var(--text-primary);
}

.upload-dialog__btn--ghost:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
</style>
