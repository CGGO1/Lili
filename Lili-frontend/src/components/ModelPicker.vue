<script setup lang="ts">
import { computed, ref, watch, nextTick } from 'vue'
import type { ChatModelOption } from '@/api/chat'

const props = defineProps<{
  /** 可选模型列表 */
  models: ChatModelOption[]
  /** 当前选中的模型 ID */
  modelValue: string
  /** 是否禁用（例如正在生成回答时） */
  disabled?: boolean
}>()

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

/** 模型列表为空时不渲染选择器 */
const visible = computed(() => props.models.length > 0)

/** 当前选中模型的显示标签 */
const currentLabel = computed(() => {
  const m = props.models.find((x) => x.id === props.modelValue)
  return m?.label ?? props.modelValue
})

const triggerRef = ref<HTMLButtonElement>()
const showDropdown = ref(false)

/** 面板的动态定位样式 */
const panelStyle = ref<Record<string, string>>({})

function toggle() {
  if (props.disabled) return
  showDropdown.value = !showDropdown.value
}

function select(id: string) {
  emit('update:modelValue', id)
  showDropdown.value = false
}

/** 点击外部关闭 */
function onBackdropClick(e: MouseEvent) {
  // 只有点击 backdrop 本身才关闭，不拦截面板内部点击
  if ((e.target as HTMLElement).classList.contains('mp__backdrop')) {
    showDropdown.value = false
  }
}

/** 判断是否含"推荐"字样 */
function isRecommended(label: string): boolean {
  return label.includes('推荐')
}

/** 根据触发器位置计算面板坐标（父容器为 position:fixed，向上弹出） */
function updatePosition() {
  if (!showDropdown.value || !triggerRef.value) return
  const rect = triggerRef.value.getBoundingClientRect()
  // 面板紧贴触发器**正上方**弹出（因为触发器在页面底部）
  panelStyle.value = {
    bottom: `${window.innerHeight - rect.top + 6}px`,
    left: `${rect.left}px`,
    minWidth: `${Math.max(rect.width, 200)}px`,
  }
}

watch(showDropdown, async (val) => {
  if (val) {
    await nextTick()
    updatePosition()
  }
})
</script>

<template>
  <div v-if="visible" class="mp" :class="{ 'is-disabled': disabled, 'is-open': showDropdown }">
    <!-- 触发器：胶囊按钮 -->
    <button
      ref="triggerRef"
      type="button"
      class="mp__trigger"
      :disabled="disabled"
      :title="currentLabel"
      @click="toggle"
    >
      <svg class="mp__trigger-icon" width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <path d="M12 2a4 4 0 0 1 4 4v2a4 4 0 0 1-8 0V6a4 4 0 0 1 4-4Z" />
        <path d="M8 14h8" />
        <path d="M10 18h4" />
        <circle cx="12" cy="11" r="1" fill="currentColor" stroke="none" />
      </svg>
      <span class="mp__trigger-text">{{ currentLabel }}</span>
      <svg class="mp__trigger-arrow" :class="{ 'is-rotated': showDropdown }" width="10" height="10" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
        <polyline points="6 9 12 15 18 9" />
      </svg>
    </button>

    <!-- 下拉面板：Teleport 到 body 避免被父级 overflow 裁剪 -->
    <Teleport to="body">
      <Transition name="mp-drop">
        <div v-if="showDropdown" class="mp__popover">
          <!-- 半透明遮罩：点击关闭 -->
          <div class="mp__backdrop" @click="onBackdropClick" />
          <!-- 面板本体：绝对定位紧跟触发器 -->
          <div class="mp__panel" :style="panelStyle">
            <div class="mp__panel-header">选择对话模型</div>
            <div class="mp__list">
              <button
                v-for="m in models"
                :key="m.id"
                type="button"
                class="mp__item"
                :class="{ 'is-active': m.id === modelValue }"
                @click="select(m.id)"
              >
                <span class="mp__item-label">{{ m.label }}</span>
                <span v-if="isRecommended(m.label)" class="mp__item-badge">推荐</span>
                <svg
                  v-if="m.id === modelValue"
                  class="mp__item-check"
                  width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"
                >
                  <polyline points="20 6 9 17 4 12" />
                </svg>
              </button>
            </div>
          </div>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<style scoped>
.mp {
  position: relative;
  display: inline-flex;
  align-items: center;
}

/* ── 触发器胶囊 ── */
.mp__trigger {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 3px 8px 3px 6px;
  border-radius: 100px;
  font-family: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  line-height: 1.3;
  color: var(--text-primary);
  background: rgba(74, 144, 217, 0.06);
  border: 1px solid rgba(74, 144, 217, 0.22);
  cursor: pointer;
  outline: none;
  transition: all 0.2s ease;
  white-space: nowrap;
  max-width: 200px;
}

.mp__trigger:hover:not(:disabled) {
  background: rgba(74, 144, 217, 0.11);
  border-color: rgba(74, 144, 217, 0.38);
  box-shadow: 0 2px 8px rgba(74, 144, 217, 0.12);
}

.mp.is-open .mp__trigger,
.mp__trigger:focus-visible {
  border-color: var(--brand-primary);
  box-shadow:
    0 0 0 3px rgba(74, 144, 217, 0.12),
    0 2px 8px rgba(74, 144, 217, 0.15);
  background: #fff;
}

.mp__trigger:disabled {
  opacity: 0.5;
  cursor: not-allowed;
  background: var(--surface-subtle);
  border-color: transparent;
}

.mp__trigger-icon {
  color: var(--brand-primary);
  flex-shrink: 0;
  opacity: 0.85;
}

.mp__trigger-text {
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 140px;
}

.mp__trigger-arrow {
  color: var(--text-muted);
  flex-shrink: 0;
  transition: transform 0.25s ease;
  margin-left: 1px;
}

.mp__trigger-arrow.is-rotated {
  transform: rotate(180deg);
}
</style>

<!-- 以下样式不需要 scoped（Teleport 到 body 的内容） -->
<style>
/* ── 浮层容器 ── */
.mp__popover {
  position: fixed;
  z-index: 9999;
  inset: 0;
}

.mp__backdrop {
  position: fixed;
  inset: 0;
  background: transparent;
}

/* ── 面板本体 ── */
.mp__panel {
  position: absolute;
  z-index: 1;
  width: auto;
  max-width: 300px;
  background: #fff;
  border: 1px solid rgba(0, 0, 0, 0.08);
  border-radius: 14px;
  box-shadow:
    0 12px 40px rgba(0, 0, 0, 0.15),
    0 4px 12px rgba(0, 0, 0, 0.08);
  overflow: hidden;
}

.mp__panel-header {
  padding: 10px 14px 6px;
  font-size: 0.7rem;
  font-weight: 700;
  letter-spacing: 0.06em;
  text-transform: uppercase;
  color: #94a3b8;
  border-bottom: 1px solid #f1f5f9;
}

/* ── 选项列表 ── */
.mp__list {
  padding: 5px 7px 8px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 320px;
  overflow-y: auto;
}

.mp__list::-webkit-scrollbar {
  width: 4px;
}
.mp__list::-webkit-scrollbar-thumb {
  background: #cbd5e1;
  border-radius: 4px;
}

.mp__item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 9px 11px;
  border: none;
  border-radius: 8px;
  background: transparent;
  font-family: inherit;
  font-size: 0.82rem;
  font-weight: 500;
  color: #334155;
  cursor: pointer;
  text-align: left;
  transition: all 0.12s ease;
  outline: none;
  position: relative;
}

.mp__item:hover {
  background: rgba(74, 144, 217, 0.07);
  transform: translateX(2px);
}

.mp__item.is-active {
  background: linear-gradient(135deg, rgba(74, 144, 217, 0.09), rgba(92, 201, 193, 0.06));
  color: #2563eb;
  font-weight: 700;
  border: 1px solid rgba(74, 144, 217, 0.13);
}

.mp__item-label {
  flex: 1;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.mp__item-badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  font-size: 0.64rem;
  font-weight: 800;
  letter-spacing: 0.03em;
  color: #fff;
  background: linear-gradient(135deg, #f59e0b, #d97706);
  border-radius: 100px;
  line-height: 1.5;
  flex-shrink: 0;
  text-shadow: 0 1px 2px rgba(0, 0, 0, 0.15);
}

.mp__item-check {
  color: #2563eb;
  flex-shrink: 0;
}

/* ── 过渡动画 ── */
.mp-drop-enter-active .mp__panel {
  transition: opacity 0.18s ease, transform 0.18s ease;
}
.mp-drop-leave-active .mp__panel {
  transition: opacity 0.1s ease, transform 0.1s ease;
}
.mp-drop-enter-from .mp__panel,
.mp-drop-leave-to .mp__panel {
  opacity: 0;
  transform: translateY(6px) scale(0.97);
}
</style>
