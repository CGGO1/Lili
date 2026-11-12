<script setup lang="ts">
import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
import * as pdfjsLib from 'pdfjs-dist'
import type { PDFDocumentProxy, RenderTask } from 'pdfjs-dist'

// worker 走 Vite 产物（new URL + import.meta.url），不依赖运行时 CDN
pdfjsLib.GlobalWorkerOptions.workerSrc = new URL(
  'pdfjs-dist/build/pdf.worker.min.mjs',
  import.meta.url,
).toString()

const props = defineProps<{
  pdf: PDFDocumentProxy
  pageNumber: number
  /** 渲染宽度（CSS 像素），由父容器 ResizeObserver 提供 */
  width: number
}>()

const canvasRef = ref<HTMLCanvasElement | null>(null)
const visible = ref(false)
let renderTask: RenderTask | null = null
let observer: IntersectionObserver | null = null
// 渲染令牌：宽度变化或卸载时自增，丢弃过期的异步渲染结果
let token = 0

// 高分屏按 2 倍图封顶，再高只是徒增显存
const MAX_PIXEL_RATIO = 2
// 视口外提前一屏开始渲染
const PRERENDER_MARGIN = '600px'

function paint() {
  const canvas = canvasRef.value
  if (!canvas || !visible.value || props.width <= 0) return
  const myToken = ++token
  const current = canvas

  ;(async () => {
    const page = await props.pdf.getPage(props.pageNumber)
    // 渲染期间发生了宽度变化 / 卸载 / 新渲染，丢弃本次结果
    if (myToken !== token || canvasRef.value !== current) return
    const ctx = current.getContext('2d')
    if (!ctx) return

    const ratio = Math.min(window.devicePixelRatio || 1, MAX_PIXEL_RATIO)
    const baseViewport = page.getViewport({ scale: 1 })
    const scale = (props.width / baseViewport.width) * ratio
    const viewport = page.getViewport({ scale })

    current.width = Math.floor(viewport.width)
    current.height = Math.floor(viewport.height)
    current.style.width = `${props.width}px`
    current.style.height = `${Math.floor(viewport.height / ratio)}px`

    renderTask = page.render({ canvasContext: ctx, viewport })
    await renderTask.promise.catch(() => undefined)
  })()
}

onMounted(() => {
  const canvas = canvasRef.value
  if (!canvas) return
  observer = new IntersectionObserver(
    (entries) => {
      if (entries.some((entry) => entry.isIntersecting)) {
        visible.value = true
        observer?.disconnect()
      }
    },
    { rootMargin: PRERENDER_MARGIN },
  )
  observer.observe(canvas)
})

onBeforeUnmount(() => {
  observer?.disconnect()
  token++
  renderTask?.cancel()
})

// 宽度变化（响应式重排）时取消旧任务并重绘
watch(
  () => [visible.value, props.width],
  () => {
    token++
    renderTask?.cancel()
    renderTask = null
    paint()
  },
)
</script>

<template>
  <canvas ref="canvasRef" class="pdf-js-canvas"></canvas>
</template>

<style scoped>
.pdf-js-canvas {
  display: block;
  width: 100%;
  margin: 0 auto 14px;
  background: #fff;
  box-shadow: 0 1px 6px rgba(15, 23, 42, 0.16);
  border-radius: 2px;
}
</style>
