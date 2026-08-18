<script setup lang="ts">
import { ref, computed, nextTick, watch } from 'vue'
import ModelPicker from '@/components/ModelPicker.vue'
import { useChatModels } from '@/composables/useChatModels'
import { useChatMediaPicker, type PendingMedia } from '@/composables/useChatMediaPicker'

const props = defineProps<{
  disabled: boolean
  loading: boolean
  placeholder?: string
  groupName?: string
}>()

const emit = defineEmits<{
  submit: [payload: { text: string; media: PendingMedia[] }]
  'update:model': [model: string]
}>()

// 模型选择器与 AI 助手页共用同一份列表和用户偏好。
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

const hint = computed(() =>
  props.disabled
    ? '请先在左侧选择一个知识库群组'
    : props.loading
      ? '正在等待回答…'
      : props.placeholder || '输入你的问题，可按 Enter 发送，Shift + Enter 换行',
)

function onPickImage() {
  if (props.disabled || props.loading) return
  fileInputRef.value?.click()
}

function onFileChange(e: Event) {
  const input = e.target as HTMLInputElement
  addFiles(Array.from(input.files ?? []))
  // 重置，确保同名文件可再次选择
  input.value = ''
}

function autoResize() {
  const el = textareaRef.value
  if (!el) return
  el.style.height = 'auto'
  const max = 200
  el.style.height = Math.min(el.scrollHeight, max) + 'px'
}

watch(text, () => {
  nextTick(autoResize)
})

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) {
    e.preventDefault()
    submit()
  }
}

function submit() {
  const v = text.value.trim()
  if (!v || props.disabled || props.loading) return
  const media = pendingMedia.value.map((p) => ({ ...p }))
  emit('submit', { text: v, media })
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
  <div class="qa-composer">
    <div class="qa-composer__wrap">
      <!-- Context chip -->
      <div v-if="groupName" class="qa-composer__context">
        <span class="qa-composer__context-dot" />
        <span class="qa-composer__context-text">正在询问：<strong>{{ groupName }}</strong></span>
      </div>

      <div class="qa-composer__shell" :class="{ 'is-disabled': disabled }">
        <textarea
          ref="textareaRef"
          v-model="text"
          :disabled="disabled || loading"
          class="qa-composer__input"
          rows="1"
          :placeholder="hint"
          @keydown="onKeydown"
        />

        <!-- 待发送媒体预览 -->
        <div v-if="pendingMedia.length" class="qa-composer__previews">
          <div v-for="m in pendingMedia" :key="m.id" class="qa-composer__preview" :class="`qa-composer__preview--${m.kind}`">
            <img v-if="m.kind === 'image'" :src="m.preview" alt="待发送图片" />
            <video v-else-if="m.kind === 'video'" :src="m.preview" muted playsinline />
            <div v-else class="qa-composer__preview-file">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                <polyline points="14 2 14 8 20 8" />
              </svg>
              <span class="qa-composer__preview-file-name">{{ m.name }}</span>
            </div>
            <button class="qa-composer__preview-remove" type="button" title="移除" @click="removeMedia(m.id)">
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
          class="qa-composer__file-input"
          @change="onFileChange"
        />

        <div class="qa-composer__bar">
          <div class="qa-composer__bar-left">
            <ModelPicker v-model="modelValue" :models="models" :disabled="loading" />
            <span v-if="models.length" class="qa-composer__kbd-sep">·</span>
            <kbd class="qa-composer__kbd">Enter</kbd>
            <span class="qa-composer__kbd-label">发送</span>
            <span class="qa-composer__kbd-sep">·</span>
            <kbd class="qa-composer__kbd">Shift + Enter</kbd>
            <span class="qa-composer__kbd-label">换行</span>
          </div>
          <div class="qa-composer__bar-right">
            <button
              class="qa-composer__icon-btn"
              type="button"
              :disabled="disabled || loading"
              title="上传文件/附件（自动切换视觉模型理解）"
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
              class="qa-composer__send"
              type="button"
              :disabled="!text.trim() || disabled || loading"
              @click="submit"
            >
              <template v-if="loading">
                <span class="qa-composer__spinner" />
                <span>生成中</span>
              </template>
              <template v-else>
                <span>发送</span>
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round">
                  <line x1="5" y1="12" x2="19" y2="12" />
                  <polyline points="12 5 19 12 12 19" />
                </svg>
              </template>
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.qa-composer {
  flex-shrink: 0;
  padding: 18px 24px 22px;
  background: linear-gradient(to top, #fff 70%, rgba(255, 255, 255, 0));
  position: relative;
}

.qa-composer__wrap {
  max-width: 860px;
  margin: 0 auto;
}

.qa-composer__context {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 8px;
  padding: 3px 12px;
  background: rgba(92, 201, 193, 0.08);
  border: 1px solid rgba(92, 201, 193, 0.2);
  border-radius: 100px;
  font-size: 0.76rem;
  color: var(--text-secondary);
}

.qa-composer__context-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand-accent);
  animation: pulse-ctx 2s ease-in-out infinite;
}

@keyframes pulse-ctx {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.4; }
}

.qa-composer__context-text strong {
  color: var(--text-primary);
  font-weight: 600;
}

/* Shell */
.qa-composer__shell {
  background: #fff;
  border: 1.5px solid var(--border-default);
  border-radius: 16px;
  padding: 12px 14px 10px;
  box-shadow:
    0 4px 14px rgba(0, 0, 0, 0.04),
    0 1px 2px rgba(0, 0, 0, 0.03);
  transition: all 0.2s ease;
}

.qa-composer__shell:focus-within {
  border-color: var(--brand-primary);
  box-shadow:
    0 0 0 4px rgba(74, 144, 217, 0.08),
    0 8px 20px rgba(74, 144, 217, 0.08);
}

.qa-composer__shell.is-disabled {
  background: var(--surface-subtle);
  opacity: 0.85;
}

.qa-composer__input {
  width: 100%;
  min-height: 44px;
  max-height: 200px;
  padding: 4px 2px;
  border: none;
  outline: none;
  resize: none;
  font-family: inherit;
  font-size: 0.96rem;
  line-height: 1.6;
  color: var(--text-primary);
  background: transparent;
}

.qa-composer__input::placeholder {
  color: var(--text-muted);
}

.qa-composer__input:disabled {
  cursor: not-allowed;
}

/* Bar */
.qa-composer__bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 8px;
  padding-top: 8px;
  border-top: 1px dashed var(--border-subtle);
}

.qa-composer__bar-left,
.qa-composer__bar-right {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  font-size: 0.72rem;
  color: var(--text-muted);
}

.qa-composer__kbd {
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

.qa-composer__kbd-label {
  margin-right: 2px;
}

.qa-composer__kbd-sep {
  opacity: 0.5;
  margin: 0 2px;
}

/* Image upload */
.qa-composer__file-input {
  display: none;
}

.qa-composer__previews {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.qa-composer__preview {
  position: relative;
  width: 64px;
  height: 64px;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid var(--border-default);
  background: var(--surface-subtle);
  animation: qa-preview-in 0.2s ease-out;
}

@keyframes qa-preview-in {
  from { opacity: 0; transform: scale(0.92); }
  to   { opacity: 1; transform: scale(1); }
}

.qa-composer__preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.qa-composer__preview video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.qa-composer__preview-file {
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

.qa-composer__preview-file-name {
  max-width: 100%;
  font-size: 0.58rem;
  line-height: 1.2;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.qa-composer__preview-remove {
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

.qa-composer__preview-remove:hover {
  background: rgba(239, 68, 68, 0.9);
}

.qa-composer__icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 8px 10px;
  color: var(--text-secondary);
  background: var(--surface-subtle);
  border: 1px solid var(--border-default);
  border-radius: 10px;
  cursor: pointer;
  transition: all 0.2s ease;
}

.qa-composer__icon-btn:hover:not(:disabled) {
  color: var(--brand-primary);
  border-color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.08);
}

.qa-composer__icon-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* Send */
.qa-composer__send {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 8px 18px;
  font-family: inherit;
  font-size: 0.84rem;
  font-weight: 600;
  letter-spacing: 0.01em;
  color: #fff;
  background: linear-gradient(135deg, var(--brand-primary), var(--brand-primary-dark));
  border: none;
  border-radius: 10px;
  cursor: pointer;
  box-shadow: 0 4px 12px rgba(74, 144, 217, 0.25);
  transition: all 0.2s ease;
}

.qa-composer__send:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 8px 18px rgba(74, 144, 217, 0.35);
}

.qa-composer__send:active:not(:disabled) {
  transform: translateY(0);
}

.qa-composer__send:disabled {
  opacity: 0.45;
  cursor: not-allowed;
  background: linear-gradient(135deg, #94a3b8, #64748b);
  box-shadow: none;
}

.qa-composer__spinner {
  display: inline-block;
  width: 12px;
  height: 12px;
  border: 2px solid rgba(255, 255, 255, 0.4);
  border-top-color: #fff;
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}
</style>
