<script setup lang="ts">
import { ref, computed, nextTick, watch } from 'vue'
import type { AssistantToolMode } from '@/types/assistant'
import type { VisibleGroup } from '@/stores/app'
import ModeSwitcher from './ModeSwitcher.vue'
import ModelPicker from '@/components/ModelPicker.vue'
import { useChatModels } from '@/composables/useChatModels'
import { useChatMediaPicker, type PendingMedia } from '@/composables/useChatMediaPicker'

const props = defineProps<{
  disabled: boolean
  streaming: boolean
  mode: AssistantToolMode
  groups: VisibleGroup[]
  selectedGroupId: number | null
}>()

const emit = defineEmits<{
  submit: [payload: { text: string; media: PendingMedia[] }]
  abort: []
  'update:mode': [mode: AssistantToolMode]
  'update:selectedGroupId': [val: number | null]
  'update:model': [model: string]
}>()

// 模型选择器与知识库问答页共用同一份列表和用户偏好。
const { models, selectedModel, selectModel } = useChatModels()

const modelValue = computed({
  get: () => selectedModel.value,
  set: (v: string) => {
    selectModel(v)
    emit('update:model', v)
  },
})

// 首次加载或回落到默认模型时，同步一次给父组件。
watch(selectedModel, (v) => emit('update:model', v), { immediate: true })

const text = ref('')
const textareaRef = ref<HTMLTextAreaElement | null>(null)

// ── 待发送媒体（本地预览 + 待上传文件）──
const { pendingMedia, addFiles, removeMedia, clearMedia } = useChatMediaPicker()
const fileInputRef = ref<HTMLInputElement | null>(null)
const uploading = ref(false)

function onPickImage() {
  if (props.disabled || props.streaming) return
  fileInputRef.value?.click()
}

function onFileChange(e: Event) {
  const input = e.target as HTMLInputElement
  addFiles(Array.from(input.files ?? []))
  // 重置，确保同名文件可再次选择
  input.value = ''
}

const groupValue = computed({
  get: () => props.selectedGroupId,
  set: (v) => emit('update:selectedGroupId', v),
})

const isKb = computed(() => props.mode === 'KB_SEARCH')
const kbBlocked = computed(() => isKb.value && props.selectedGroupId === null)

const placeholder = computed(() => {
  if (props.disabled) return '请先在左侧选择或新建一个会话'
  if (kbBlocked.value) return '请先选择要检索的知识库群组'
  if (props.streaming) return '正在接收回答…（按 Esc 中断）'
  return props.mode === 'CHAT'
    ? '和 Lili 聊点什么？按 Enter 发送 / Shift + Enter 换行'
    : '在知识库中提问，答案会附带证据引用'
})

function autoResize() {
  const el = textareaRef.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = Math.min(el.scrollHeight, 200) + 'px'
}

watch(text, () => nextTick(autoResize))

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    submit()
    return
  }
  if (e.key === 'Escape' && props.streaming) {
    e.preventDefault()
    emit('abort')
  }
}

function submit() {
  const v = text.value.trim()
  if ((!v && pendingMedia.value.length === 0) || props.disabled || props.streaming || kbBlocked.value) return
  const media = pendingMedia.value.map((p) => ({ ...p }))
  emit('submit', { text: v, media })
  // 清空输入框与待发送媒体（预览 URL 一并释放）
  clearMedia()
  text.value = ''
  nextTick(autoResize)
}

function focus() {
  textareaRef.value?.focus()
}

function setText(value: string) {
  text.value = value
  nextTick(() => {
    autoResize()
    textareaRef.value?.focus()
  })
}

defineExpose({ focus, setText })
</script>

<template>
  <div class="acx">
    <div class="acx__wrap">
      <div class="acx__shell" :class="{ 'is-disabled': disabled, 'is-kb': isKb, 'is-streaming': streaming }">
        <!-- Meta bar -->
        <div class="acx__meta">
          <ModeSwitcher :mode="mode" @update:mode="(m) => emit('update:mode', m)" />

          <!-- KB picker (only in KB_SEARCH) -->
          <div v-if="isKb" class="acx__kb">
            <svg class="acx__kb-icon" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <ellipse cx="12" cy="5" rx="9" ry="3" />
              <path d="M3 5v7c0 1.7 4 3 9 3s9-1.3 9-3V5" />
              <path d="M3 12v7c0 1.7 4 3 9 3s9-1.3 9-3v-7" />
            </svg>
            <select v-model="groupValue" class="acx__kb-select" :class="{ 'is-empty': selectedGroupId === null }">
              <option :value="null" disabled>选择知识库…</option>
              <option v-for="g in groups" :key="g.groupId" :value="g.groupId">
                {{ g.groupName }} · {{ g.relation === 'OWNER' ? '管理员' : '成员' }}
              </option>
            </select>
          </div>

          <div class="acx__spacer" />

          <!-- Status indicator -->
          <div v-if="streaming" class="acx__status">
            <span class="acx__status-dot" />
            <span>streaming</span>
          </div>
        </div>

        <!-- Textarea -->
        <textarea
          ref="textareaRef"
          v-model="text"
          :disabled="disabled"
          class="acx__input"
          rows="1"
          :placeholder="placeholder"
          @keydown="onKeydown"
        />

        <!-- Pending media previews -->
        <div v-if="pendingMedia.length" class="acx__previews">
          <div v-for="m in pendingMedia" :key="m.id" class="acx__preview" :class="`acx__preview--${m.kind}`">
            <img v-if="m.kind === 'image'" :src="m.preview" alt="待发送图片" />
            <video v-else-if="m.kind === 'video'" :src="m.preview" muted playsinline />
            <div v-else class="acx__preview-file">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                <polyline points="14 2 14 8 20 8" />
              </svg>
              <span class="acx__preview-file-name">{{ m.name }}</span>
            </div>
            <button class="acx__preview-remove" type="button" title="移除" @click="removeMedia(m.id)">
              <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                <line x1="18" y1="6" x2="6" y2="18" />
                <line x1="6" y1="6" x2="18" y2="18" />
              </svg>
            </button>
          </div>
        </div>

        <input
          ref="fileInputRef"
          type="file"
          accept="image/*,video/*,.pdf,.txt,.md,.csv,.json,.xls,.xlsx,.doc,.docx,.ppt,.pptx,.zip,.rar,.7z"
          multiple
          class="acx__file-input"
          @change="onFileChange"
        />

        <!-- Action bar -->
        <div class="acx__bar">
          <div class="acx__hints">
            <ModelPicker v-model="modelValue" :models="models" :disabled="streaming" />
            <span v-if="models.length" class="acx__sep">·</span>
            <kbd>Enter</kbd><span>发送</span>
            <span class="acx__sep">·</span>
            <kbd>Shift + Enter</kbd><span>换行</span>
            <template v-if="streaming">
              <span class="acx__sep">·</span>
              <kbd>Esc</kbd><span>中断</span>
            </template>
          </div>

          <button
            class="acx__btn acx__btn--icon"
            type="button"
            :disabled="disabled || kbBlocked"
            title="上传文件/附件"
            @click="onPickImage"
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
              <polyline points="14 2 14 8 20 8" />
              <line x1="12" y1="15" x2="12" y2="3" />
              <polyline points="8 7 12 3 16 7" />
            </svg>
          </button>

          <button
            v-if="streaming"
            class="acx__btn acx__btn--abort"
            type="button"
            @click="emit('abort')"
          >
            <span class="acx__btn-square" />
            <span>停止</span>
          </button>
          <button
            v-else
            class="acx__btn acx__btn--send"
            type="button"
            :disabled="(!text.trim() && pendingMedia.length === 0) || disabled || kbBlocked"
            @click="submit"
          >
            <span>发送</span>
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
              <line x1="5" y1="12" x2="19" y2="12" />
              <polyline points="12 5 19 12 12 19" />
            </svg>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.acx {
  flex-shrink: 0;
  padding: 18px 24px 22px;
  background: linear-gradient(to top, #fff 70%, rgba(255, 255, 255, 0));
  position: relative;
  z-index: 4;
}

.acx__wrap {
  max-width: 900px;
  margin: 0 auto;
}

/* Shell */
.acx__shell {
  background: #fff;
  border: 1.5px solid var(--border-default);
  border-radius: 16px;
  padding: 12px 14px 10px;
  box-shadow:
    0 4px 14px rgba(0, 0, 0, 0.04),
    0 1px 2px rgba(0, 0, 0, 0.03);
  transition: all 0.25s ease;
}

.acx__shell:focus-within {
  border-color: var(--brand-primary);
  box-shadow:
    0 0 0 4px rgba(74, 144, 217, 0.08),
    0 8px 20px rgba(74, 144, 217, 0.08);
}

.acx__shell.is-kb {
  border-color: rgba(92, 201, 193, 0.35);
}

.acx__shell.is-kb:focus-within {
  border-color: var(--brand-accent-dark);
  box-shadow:
    0 0 0 4px rgba(92, 201, 193, 0.1),
    0 8px 20px rgba(92, 201, 193, 0.1);
}

.acx__shell.is-streaming {
  border-color: var(--brand-accent);
  box-shadow:
    0 0 0 3px rgba(92, 201, 193, 0.15),
    0 8px 20px rgba(0, 0, 0, 0.05);
  animation: acx-breathing 2.5s ease-in-out infinite;
}

@keyframes acx-breathing {
  0%, 100% { box-shadow: 0 0 0 3px rgba(92, 201, 193, 0.15), 0 8px 20px rgba(0, 0, 0, 0.05); }
  50%     { box-shadow: 0 0 0 5px rgba(92, 201, 193, 0.22), 0 8px 20px rgba(0, 0, 0, 0.05); }
}

.acx__shell.is-disabled {
  opacity: 0.7;
  background: var(--surface-subtle);
}

/* Meta */
.acx__meta {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-bottom: 8px;
  border-bottom: 1px dashed var(--border-subtle);
  flex-wrap: wrap;
}

.acx__kb {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px 4px 8px;
  background: rgba(92, 201, 193, 0.08);
  border: 1px solid rgba(92, 201, 193, 0.25);
  border-radius: 100px;
  animation: acx-kb-in 0.25s ease-out;
}

@keyframes acx-kb-in {
  from { opacity: 0; transform: translateX(-4px); }
  to   { opacity: 1; transform: translateX(0); }
}

.acx__kb-icon {
  color: var(--brand-accent-dark);
  flex-shrink: 0;
}

.acx__kb-select {
  font-family: inherit;
  font-size: 0.78rem;
  font-weight: 500;
  color: var(--text-primary);
  background: transparent;
  border: none;
  outline: none;
  cursor: pointer;
  max-width: 200px;
  padding-right: 4px;
}

.acx__kb-select:disabled {
  cursor: not-allowed;
}

.acx__kb-select.is-empty {
  color: #b45309;
}

.acx__kb-select option {
  background: #fff;
  color: var(--text-primary);
}

.acx__spacer {
  flex: 1;
}

.acx__status {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.68rem;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--brand-accent-dark);
}

.acx__status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand-accent);
  box-shadow: 0 0 8px rgba(92, 201, 193, 0.8);
  animation: acx-pulse 1s ease-in-out infinite;
}

@keyframes acx-pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50%     { opacity: 0.4; transform: scale(0.75); }
}

/* Input */
.acx__input {
  width: 100%;
  min-height: 44px;
  max-height: 200px;
  margin-top: 8px;
  padding: 4px 2px 0;
  border: none;
  outline: none;
  resize: none;
  font-family: inherit;
  font-size: 0.96rem;
  line-height: 1.6;
  color: var(--text-primary);
  background: transparent;
  caret-color: var(--brand-primary);
}

.acx__input::placeholder {
  color: var(--text-muted);
}

.acx__input:disabled {
  cursor: not-allowed;
}

/* Bar */
.acx__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--border-subtle);
}

.acx__hints {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 0.72rem;
  color: var(--text-muted);
}

.acx__hints kbd {
  display: inline-block;
  padding: 2px 7px;
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.68rem;
  font-weight: 600;
  color: var(--text-secondary);
  background: var(--surface-subtle);
  border: 1px solid var(--border-default);
  border-radius: 4px;
  box-shadow: 0 1px 0 var(--border-default);
}

.acx__sep {
  opacity: 0.5;
  margin: 0 2px;
}

/* Buttons */
.acx__btn {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 8px 18px;
  font-family: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  letter-spacing: 0.01em;
  border: none;
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.2s ease;
}

.acx__btn--send {
  color: #fff;
  background: linear-gradient(135deg, var(--brand-primary), var(--brand-primary-dark));
  box-shadow: 0 4px 12px rgba(74, 144, 217, 0.25);
}

.acx__shell.is-kb .acx__btn--send {
  background: linear-gradient(135deg, var(--brand-accent), var(--brand-accent-dark));
  box-shadow: 0 4px 12px rgba(92, 201, 193, 0.3);
}

.acx__btn--send:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 8px 18px rgba(74, 144, 217, 0.35);
}

.acx__shell.is-kb .acx__btn--send:hover:not(:disabled) {
  box-shadow: 0 8px 18px rgba(92, 201, 193, 0.4);
}

.acx__btn--send:disabled {
  opacity: 0.45;
  cursor: not-allowed;
  background: linear-gradient(135deg, #94a3b8, #64748b);
  box-shadow: none;
}

.acx__btn--abort {
  color: #dc2626;
  background: #fff;
  border: 1px solid rgba(239, 68, 68, 0.35);
}

.acx__btn--abort:hover {
  background: rgba(239, 68, 68, 0.06);
  border-color: #ef4444;
}

.acx__btn-square {
  display: inline-block;
  width: 9px;
  height: 9px;
  background: #ef4444;
  border-radius: 2px;
}

/* Image upload */
.acx__file-input {
  display: none;
}

.acx__previews {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.acx__preview {
  position: relative;
  width: 64px;
  height: 64px;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid var(--border-default);
  background: var(--surface-subtle);
  animation: acx-preview-in 0.2s ease-out;
}

@keyframes acx-preview-in {
  from { opacity: 0; transform: scale(0.92); }
  to   { opacity: 1; transform: scale(1); }
}

.acx__preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.acx__preview video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.acx__preview-file {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 4px;
  color: var(--text-secondary);
  background: #fff;
  box-sizing: border-box;
}

.acx__preview-file-name {
  max-width: 100%;
  font-size: 0.58rem;
  line-height: 1.2;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.acx__preview-remove {
  position: absolute;
  top: 3px;
  right: 3px;
  width: 18px;
  height: 18px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: none;
  border-radius: 50%;
  color: #fff;
  background: rgba(15, 23, 42, 0.62);
  cursor: pointer;
  transition: background 0.15s ease;
}

.acx__preview-remove:hover {
  background: rgba(239, 68, 68, 0.9);
}

.acx__btn--icon {
  color: var(--text-secondary);
  background: var(--surface-subtle);
  border: 1px solid var(--border-default);
  padding: 8px 10px;
}

.acx__btn--icon:hover:not(:disabled) {
  color: var(--brand-primary);
  border-color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.08);
}

.acx__btn--icon:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
</style>
