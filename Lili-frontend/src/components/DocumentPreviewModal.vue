<script setup lang="ts">
import { computed, nextTick, ref, watch, defineAsyncComponent, onBeforeUnmount } from 'vue'
import type { PDFDocumentProxy } from 'pdfjs-dist'
import hljs from 'highlight.js'
import 'highlight.js/styles/github.css'
import * as XLSX from 'xlsx'
import { fetchDocumentPreview, downloadDocument, type DocumentItem } from '@/api/document'
import { extractApiError } from '@/api/http'
import { renderMarkdownSafe } from '@/utils/markdown'
import { csvToMarkdown } from '@/utils/csvToMarkdown'
import { loadPdfDocument } from '@/utils/pdfLoader'
import '@js-preview/excel/lib/index.css'

// PDF 组件按需异步加载（含 pdfjs-dist），不拖累首屏
const PdfPage = defineAsyncComponent(() => import('./PdfPage.vue'))

const props = defineProps<{
  visible: boolean
  document: DocumentItem | null
}>()

const emit = defineEmits<{
  (e: 'update:visible', value: boolean): void
}>()

const loading = ref(false)
const downloading = ref(false)
const error = ref('')
const htmlContent = ref('')
const textContent = ref('')
const codeHtml = ref('')
const pdfUrl = ref('')
const imageUrl = ref('')

// PDF（pdf.js 画布渲染）
const isPdf = ref(false)
const pdfDoc = ref<PDFDocumentProxy | null>(null)
const pdfPageCount = ref(0)
const pdfWidth = ref(0)
const pdfContainerRef = ref<HTMLElement | null>(null)
let pdfResizeObserver: ResizeObserver | null = null

// DOCX（docx-preview 真实 HTML）
const isDocx = ref(false)
const docxContainer = ref<HTMLElement | null>(null)

// XLSX/XLS（@js-preview/excel 真表格，失败时回退 SheetJS）
const isXlsx = ref(false)
const xlsxContainer = ref<HTMLElement | null>(null)
let xlsxPreviewer: { destroy: () => void } | null = null

const normalizedFileExt = computed(() => {
  const ext = props.document?.fileExt?.toLowerCase() ?? ''
  return ext.startsWith('.') ? ext.slice(1) : ext
})

const fileMetaItems = computed(() => {
  if (!props.document) return []
  return [
    fileTypeLabel(normalizedFileExt.value),
    formatFileSize(props.document.fileSize),
    statusLabel(props.document.status),
    props.document.uploaderDisplayName ? `\u4e0a\u4f20\u8005\uff1a${props.document.uploaderDisplayName}` : '',
    props.document.uploadedAt ? formatDateTime(props.document.uploadedAt) : '',
  ].filter(Boolean)
})

watch(
  () => [props.visible, props.document] as const,
  async ([visible, doc]) => {
    if (!visible || !doc) return

    loading.value = true
    error.value = ''
    htmlContent.value = ''
    textContent.value = ''
    codeHtml.value = ''
    // 复位各预览态与资源
    resetPreviews()
    revokeImageUrl()
    revokePdfUrl()

    try {
      const ext = normalizedFileExt.value

      if (ext === 'pdf') {
        const blob = await downloadDocument(doc.documentId, doc.groupId)
        await loadPdf(blob)
      } else if (isImageExt(ext)) {
        // 图片直接取原文件二进制展示，绕过后端文本解析（图片无文本可喂）
        const blob = await downloadDocument(doc.documentId, doc.groupId)
        imageUrl.value = URL.createObjectURL(blob)
      } else if (ext === 'docx') {
        // 借鉴 ragent：Word 文档走 docx-preview 客户端渲染真实 HTML（保留排版/表格/样式），
        // 不再把后端纯文本解析结果当 Markdown 渲染（旧逻辑会丢失所有格式）。
        const blob = await downloadDocument(doc.documentId, doc.groupId)
        isDocx.value = true
        await nextTick()
        await renderDocxWithPreview(blob)
      } else if (ext === 'xlsx' || ext === 'xls') {
        // 借鉴 ragent：xlsx/xls 用 @js-preview/excel（exceljs + x-data-spreadsheet）渲染真表格，
        // 保留多 sheet 页签、合并单元格与单元格样式；失败回退 SheetJS HTML 表格。
        const blob = await downloadDocument(doc.documentId, doc.groupId)
        isXlsx.value = true
        await nextTick()
        await renderXlsxWithExcel(blob)
      } else if (ext === 'csv' || ext === 'tsv') {
        // 借鉴 ragent：CSV/TSV 转为 Markdown 表格渲染，而非纯文本
        const blob = await downloadDocument(doc.documentId, doc.groupId)
        const text = await blob.text()
        const md = csvToMarkdown(text, ext === 'tsv' ? '\t' : ',')
        htmlContent.value = await renderDocumentMarkdown(md)
      } else if (ext === 'md' || ext === 'markdown' || ext === 'doc' || ext === 'txt') {
        const preview = await fetchDocumentPreview(doc.documentId, doc.groupId)
        const mdText = preview.previewText || '*(\u6682\u65e0\u5185\u5bb9)*'
        htmlContent.value = await renderDocumentMarkdown(mdText)
      } else if (ext === 'pptx' || ext === 'ppt') {
        // PPT 走后端文本卡片（ragent 不预览 PPT，此处保留 Lili 既有能力）
        const preview = await fetchDocumentPreview(doc.documentId, doc.groupId)
        const mdText = preview.previewText || ''
        htmlContent.value = mdText ? renderPptxCards(mdText) : '<p>(\u6682\u65e0\u5185\u5bb9)</p>'
      } else {
        const preview = await fetchDocumentPreview(doc.documentId, doc.groupId)
        const raw = preview.previewText || '(\u6682\u65e0\u6587\u672c\u5185\u5bb9)'
        codeHtml.value = highlightCode(raw, ext)
      }
    } catch (err) {
      error.value = extractApiError(err, '\u52a0\u8f7d\u9884\u89c8\u5931\u8d25')
    } finally {
      loading.value = false
    }
  },
)

// 复位所有预览态与第三方实例（避免样式/worker 残留）
function resetPreviews() {
  isPdf.value = false
  isDocx.value = false
  isXlsx.value = false
  if (pdfDoc.value) {
    pdfDoc.value.destroy().catch(() => undefined)
    pdfDoc.value = null
  }
  pdfPageCount.value = 0
  pdfResizeObserver?.disconnect()
  pdfResizeObserver = null
  try {
    xlsxPreviewer?.destroy()
  } catch {
    /* noop */
  }
  xlsxPreviewer = null
  if (docxContainer.value) docxContainer.value.innerHTML = ''
}

function close() {
  revokeImageUrl()
  revokePdfUrl()
  resetPreviews()
  emit('update:visible', false)
}

function revokePdfUrl() {
  if (!pdfUrl.value) return
  URL.revokeObjectURL(pdfUrl.value)
  pdfUrl.value = ''
}

function revokeImageUrl() {
  if (!imageUrl.value) return
  URL.revokeObjectURL(imageUrl.value)
  imageUrl.value = ''
}

function isImageExt(ext: string): boolean {
  return ['jpg', 'jpeg', 'png', 'gif', 'bmp', 'webp', 'svg'].includes(ext)
}

// PDF：pdf.js 自行绘制到 canvas（借鉴 ragent 的 PdfPreview）
async function loadPdf(blob: Blob) {
  const data = await blob.arrayBuffer()
  const pdf = await loadPdfDocument(data)
  if (!pdf) return
  pdfDoc.value = pdf
  pdfPageCount.value = pdf.numPages
  isPdf.value = true
  await nextTick()
  const container = pdfContainerRef.value
  if (container) {
    pdfWidth.value = container.clientWidth || 600
    pdfResizeObserver?.disconnect()
    pdfResizeObserver = new ResizeObserver(() => {
      if (pdfContainerRef.value) pdfWidth.value = pdfContainerRef.value.clientWidth
    })
    pdfResizeObserver.observe(container)
  }
}

// docx/md 渲染：docx 解析产出的图片占位 ![#](位置占位) 转为文字提示，避免破图
function renderDocumentMarkdown(md: string): string {
  const cleaned = md.replace(/!\[图片-(\d+)\]\(位置占位\)/g, '【图片 $1】')
  return renderMarkdownSafe(cleaned)
}

// DOCX 预览：基于 docx-preview 在客户端把 .docx 二进制渲染为真实 HTML（保留表格/样式/分页），
// 与 ragent 的 DocxPreview 思路一致；采用动态 import 做按需加载，避免拖累首屏体积。
// 失败时回退到后端纯文本预览，保证可用性。
async function renderDocxWithPreview(blob: Blob) {
  const container = docxContainer.value
  if (!container) return
  container.innerHTML = ''
  try {
    const { renderAsync } = await import('docx-preview')
    await renderAsync(blob, container, container, {
      className: 'docx',
      inWrapper: true,
      breakPages: true,
      // 不套用 A4 固定宽高：正文按弹窗宽度排版，短文档不会撑出整页空白
      ignoreWidth: true,
      ignoreHeight: true,
      renderHeaders: true,
      renderFooters: true,
      renderFootnotes: true,
      renderEndnotes: true,
      useBase64URL: true,
    })
  } catch (err) {
    console.warn('[DocumentPreview] docx-preview 渲染失败，回退纯文本预览', err)
    const doc = props.document
    if (!doc) return
    const preview = await fetchDocumentPreview(doc.documentId, doc.groupId)
    isDocx.value = false
    htmlContent.value = await renderDocumentMarkdown(preview.previewText || '*(\u6682\u65e0\u5185\u5bb9)*')
  }
}

// XLSX/XLS 预览：@js-preview/excel 渲染真表格（多 sheet / 合并单元格 / 单元格样式），
// 借鉴 ragent 的 SpreadsheetPreview；失败时回退到既有 SheetJS HTML 表格。
async function renderXlsxWithExcel(blob: Blob) {
  const container = xlsxContainer.value
  if (!container) return
  container.replaceChildren()
  let bytes: Uint8Array | null = null
  try {
    const buffer = await blob.arrayBuffer()
    bytes = new Uint8Array(buffer)
    const mod = await import('@js-preview/excel')
    xlsxPreviewer = mod.default.init(container)
    await xlsxPreviewer.preview(bytes)
  } catch (err) {
    console.warn('[DocumentPreview] @js-preview/excel 渲染失败，回退 SheetJS', err)
    try {
      xlsxPreviewer?.destroy()
    } catch {
      /* noop */
    }
    xlsxPreviewer = null
    if (bytes) {
      isXlsx.value = false
      htmlContent.value = renderXlsxWithSheetJS(bytes)
    }
  }
}

// 扩展名 → highlight.js 语言名映射（代码/文本类预览高亮）
const CODE_LANG_MAP: Record<string, string> = {
  js: 'javascript', jsx: 'javascript', mjs: 'javascript', cjs: 'javascript',
  ts: 'typescript', tsx: 'typescript',
  py: 'python', rb: 'ruby', php: 'php', go: 'go', rs: 'rust',
  java: 'java', kt: 'kotlin', kts: 'kotlin',
  c: 'c', cpp: 'cpp', cc: 'cpp', h: 'c', hpp: 'cpp',
  cs: 'csharp', sh: 'bash', bash: 'bash', zsh: 'bash',
  ps1: 'powershell', pl: 'perl', pm: 'perl',
  swift: 'swift', r: 'r', m: 'objectivec', mm: 'objectivec',
  dart: 'dart', scala: 'scala', groovy: 'groovy', vue: 'xml', svelte: 'xml',
  json: 'json', xml: 'xml', html: 'xml', htm: 'xml',
  yml: 'yaml', yaml: 'yaml', toml: 'ini',
  sql: 'sql', css: 'css', scss: 'scss', less: 'less',
  md: 'markdown', log: 'plaintext', txt: 'plaintext',
  properties: 'ini', ini: 'ini', cfg: 'ini', conf: 'ini', config: 'ini',
}

function escapeHtml(s: string): string {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
}

// 代码/文本类预览：用 highlight.js 做语法高亮（按扩展名指定语言，失败回退转义纯文本）
function highlightCode(text: string, ext: string): string {
  const lang = CODE_LANG_MAP[ext]
  try {
    const result = lang && hljs.getLanguage(lang)
      ? hljs.highlight(text, { language: lang })
      : hljs.highlightAuto(text)
    return result.value
  } catch {
    return escapeHtml(text)
  }
}

// xlsx/xls 预览：SheetJS 解析原始文件渲染表格（@js-preview/excel 失败时的回退方案）。
// 内容与 RAG 切片同源（同为抽取单元格文本），仅渲染器不同。超过阈值行数截断以保性能。
function renderXlsxWithSheetJS(data: Uint8Array): string {
  try {
    const wb = XLSX.read(data, { type: 'array' })
    const MAX_ROWS = 1000
    const parts: string[] = []
    for (const name of wb.SheetNames) {
      const sheet = wb.Sheets[name]
      if (!sheet) continue
      const ref = sheet['!ref']
      let limited = sheet
      let truncated = false
      if (ref) {
        const range = XLSX.utils.decode_range(ref)
        const endRow = Math.min(range.e.r, MAX_ROWS - 1)
        truncated = endRow < range.e.r
        if (truncated) {
          limited = {
            ...sheet,
            '!ref': XLSX.utils.encode_range({ s: range.s, e: { r: endRow, c: range.e.c } }),
          }
        }
      }
      const tableHtml = XLSX.utils.sheet_to_html(limited, { header: '1' })
      parts.push(
        `<h3 class="xlsx-sheet-title">${escapeHtml(name)}</h3>` +
          tableHtml +
          (truncated ? `<p class="xlsx-truncated">（仅显示前 ${MAX_ROWS} 行，完整内容见检索 / 下载）</p>` : ''),
      )
    }
    if (!parts.length) return '<p>(空表)</p>'
    return `<div class="xlsx-sheets">${parts.join('')}</div>`
  } catch {
    return '<p>(表格解析失败)</p>'
  }
}

async function downloadCurrentDocument() {
  const doc = props.document
  if (!doc || downloading.value) return

  downloading.value = true
  try {
    const blob = await downloadDocument(doc.documentId, doc.groupId)
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = doc.fileName
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    URL.revokeObjectURL(url)
  } catch (err) {
    error.value = extractApiError(err, '\u4e0b\u8f7d\u6587\u6863\u5931\u8d25')
  } finally {
    downloading.value = false
  }
}

// pptx：按 "## 幻灯片 N" 切分，每段包成一张卡片
function renderPptxCards(md: string): string {
  const raw = renderMarkdownSafe(md)
  return raw
    .split(/(?=<h2>幻灯片)/)
    .map((b) => b.trim())
    .filter((b) => b.length > 0)
    .map((b) => `<section class="pptx-slide">${b}</section>`)
    .join('')
}

function fileTypeLabel(ext: string | null): string {
  switch (ext?.toLowerCase()) {
    case 'pdf': return 'PDF \u6587\u6863'
    case 'md':
    case 'markdown': return 'Markdown'
    case 'txt': return '\u6587\u672c\u6587\u4ef6'
    case 'doc':
    case 'docx': return 'Word \u6587\u6863'
    case 'xlsx':
    case 'xls': return 'Excel \u8868\u683c'
    case 'pptx':
    case 'ppt': return 'PPT \u6f14\u793a'
    case 'csv':
    case 'tsv': return 'CSV \u6570\u636e'
    case 'json':
    case 'xml':
    case 'yaml':
    case 'yml':
    case 'toml': return '\u6570\u636e\u6587\u4ef6'
    case 'html':
    case 'htm': return '\u7f51\u9875'
    case 'sql': return 'SQL \u811a\u672c'
    case 'js':
    case 'ts':
    case 'jsx':
    case 'tsx':
    case 'java':
    case 'py':
    case 'go':
    case 'php':
    case 'vue':
    case 'c':
    case 'cpp':
    case 'h':
    case 'cs':
    case 'rb':
    case 'sh': return '\u4ee3\u7801\u6587\u4ef6'
    case 'jpg':
    case 'jpeg':
    case 'png':
    case 'gif':
    case 'bmp':
    case 'webp':
    case 'svg': return '\u56fe\u7247'
    default: return '\u6587\u6863'
  }
}

function statusLabel(status: string | null): string {
  switch (status) {
    case 'READY': return '\u5c31\u7eea'
    case 'PROCESSING': return '\u89e3\u6790\u4e2d'
    case 'PENDING': return '\u7b49\u5f85\u89e3\u6790'
    case 'FAILED': return '\u89e3\u6790\u5931\u8d25'
    default: return status ?? ''
  }
}

function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function formatDateTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return date.toLocaleString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  })
}

onBeforeUnmount(() => {
  resetPreviews()
})
</script>

<template>
  <el-dialog
    :model-value="visible"
    width="min(1120px, calc(100vw - 48px))"
    top="4vh"
    class="document-reader-dialog"
    :close-on-click-modal="true"
    :append-to-body="false"
    :show-close="false"
    @update:model-value="(val: boolean) => { if (!val) close() }"
  >
    <template #header>
      <div class="reader-header">
        <div class="reader-title-group">
          <h2 class="reader-title">{{ document?.fileName ?? '\u6587\u6863\u9884\u89c8' }}</h2>
          <div v-if="fileMetaItems.length" class="reader-meta">
            <span
              v-for="item in fileMetaItems"
              :key="item"
              class="reader-meta__item"
            >
              {{ item }}
            </span>
          </div>
        </div>

        <div class="reader-actions">
          <button
            class="reader-icon-btn"
            type="button"
            title="&#x4E0B;&#x8F7D;&#x6587;&#x6863;"
            :disabled="!document || downloading"
            @click="downloadCurrentDocument"
          >
            <span v-if="downloading" class="reader-btn-spinner" />
            <svg
              v-else
              width="17"
              height="17"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4" />
              <polyline points="7 10 12 15 17 10" />
              <line x1="12" y1="15" x2="12" y2="3" />
            </svg>
          </button>
          <button class="reader-icon-btn" type="button" title="&#x5173;&#x95ED;&#x9884;&#x89C8;" @click="close">
            <svg
              width="17"
              height="17"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.8"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M18 6 6 18" />
              <path d="m6 6 12 12" />
            </svg>
          </button>
        </div>
      </div>
    </template>

    <div class="reader-body">
      <div v-if="loading" class="preview-state">
        <div class="spinner"></div>
        <p>&#x52A0;&#x8F7D;&#x9884;&#x89C8;&#x4E2D;...</p>
      </div>

      <div v-else-if="error" class="preview-state preview-error">
        <svg width="40" height="40" viewBox="0 0 24 24" fill="none">
          <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="1.5" />
          <path d="M12 8V12M12 16H12.01" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
        </svg>
        <p>{{ error }}</p>
      </div>

      <div v-else-if="imageUrl" class="preview-image">
        <img :src="imageUrl" class="preview-image__img" alt="文档图片预览" />
      </div>

      <div v-else-if="isPdf" ref="pdfContainerRef" class="preview-pdf-js">
        <PdfPage
          v-for="n in pdfPageCount"
          :key="n"
          :pdf="pdfDoc"
          :page-number="n"
          :width="pdfWidth"
        />
      </div>

      <div v-else-if="isDocx" class="preview-docx">
        <div ref="docxContainer" class="docx-render-container"></div>
      </div>

      <div v-else-if="isXlsx" class="preview-xlsx">
        <div ref="xlsxContainer" class="xlsx-preview-container"></div>
      </div>

      <div v-else-if="htmlContent" class="preview-markdown-wrapper">
        <div class="preview-markdown" v-html="htmlContent"></div>
      </div>

      <div v-else class="preview-text">
        <pre class="hljs"><code class="hljs" v-html="codeHtml"></code></pre>
      </div>
    </div>
  </el-dialog>
</template>

<style scoped>
.reader-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 20px;
  min-width: 0;
}

.reader-title-group {
  min-width: 0;
}

.reader-title {
  margin: 0;
  color: var(--text-primary);
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0;
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.reader-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 9px;
}

.reader-meta__item {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 3px 9px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: var(--radius-xs);
  background: rgba(248, 250, 252, 0.9);
  color: var(--text-secondary);
  font-size: 12px;
  font-weight: 600;
  line-height: 1.3;
}

.reader-actions {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
}

.reader-icon-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface-white);
  color: var(--text-secondary);
  transition:
    border-color var(--ease-out),
    color var(--ease-out),
    background var(--ease-out),
    transform var(--ease-out);
}

.reader-icon-btn:hover:not(:disabled) {
  border-color: rgba(74, 144, 217, 0.45);
  background: var(--surface-accent);
  color: var(--brand-primary-dark);
  transform: translateY(-1px);
}

.reader-icon-btn:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.reader-btn-spinner {
  width: 15px;
  height: 15px;
  border: 2px solid rgba(74, 144, 217, 0.2);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

.reader-body {
  min-height: 420px;
  height: min(76vh, 820px);
  overflow: hidden;
  border-top: 1px solid var(--border-subtle);
  background:
    linear-gradient(90deg, rgba(248, 250, 252, 0.78), rgba(255, 255, 255, 0.98) 24%, rgba(255, 255, 255, 0.98) 76%, rgba(248, 250, 252, 0.78)),
    var(--surface-subtle);
}

.preview-state {
  display: flex;
  min-height: 100%;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 64px 24px;
  text-align: center;
}

.preview-state p {
  margin-top: 14px;
  color: var(--text-muted);
  font-size: 14px;
}

.preview-error {
  color: var(--el-color-danger);
}

.preview-error svg {
  margin: 0 auto;
}

.preview-error p {
  color: var(--el-color-danger);
}

.spinner {
  width: 32px;
  height: 32px;
  border: 3px solid var(--surface-muted);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.preview-image {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  padding: 18px;
  background: #f1f5f9;
}

.preview-image__img {
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  background: var(--surface-white);
  box-shadow: var(--shadow-sm);
}

/* ── PDF（pdf.js 画布）── */
.preview-pdf-js {
  height: 100%;
  overflow-y: auto;
  padding: 18px;
  background: #e9eef5;
}

/* ── docx（docx-preview 渲染的真实 HTML）── */
.preview-docx {
  height: 100%;
  overflow: auto;
  padding: 18px;
  background: #eef2f7;
}

.docx-render-container {
  min-height: 100%;
}

.docx-render-container .docx-wrapper {
  margin: 0 auto;
  background: var(--surface-white);
  box-shadow: var(--shadow-sm);
}

/* ── xlsx（@js-preview/excel 真表格）── */
.preview-xlsx {
  height: 100%;
  overflow: hidden;
  background: var(--surface-white);
}

.xlsx-preview-container {
  height: 100%;
  width: 100%;
}

.preview-text,
.preview-markdown-wrapper {
  height: 100%;
  overflow-y: auto;
  padding: 34px clamp(22px, 5vw, 64px) 56px;
}

.preview-text pre,
.preview-markdown {
  width: min(760px, 100%);
  margin: 0 auto;
  border: 1px solid rgba(226, 232, 240, 0.9);
  border-radius: var(--radius-md);
  background: var(--surface-white);
  box-shadow: var(--shadow-sm);
}

.preview-text pre {
  padding: 26px 30px;
  color: var(--text-primary);
  font-family: 'JetBrains Mono', 'Noto Sans SC', monospace;
  font-size: 13.5px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
}

.preview-markdown {
  padding: 34px clamp(24px, 4vw, 48px) 54px;
}
</style>

<style>
.document-reader-dialog.el-dialog {
  overflow: hidden;
  border: 1px solid rgba(226, 232, 240, 0.92);
  border-radius: var(--radius-md);
  background: var(--surface-white);
  box-shadow: 0 24px 70px rgba(30, 41, 59, 0.18);
}

.document-reader-dialog .el-dialog__header {
  margin: 0;
  padding: 20px 24px 18px;
  border-bottom: 0;
  background: linear-gradient(180deg, #ffffff 0%, #fbfdff 100%);
}

.document-reader-dialog .el-dialog__body {
  padding: 0;
}

.preview-markdown-wrapper .preview-markdown {
  color: var(--text-primary);
  font-size: 15px;
  line-height: 1.85;
}

.preview-markdown-wrapper h1,
.preview-markdown-wrapper h2,
.preview-markdown-wrapper h3,
.preview-markdown-wrapper h4,
.preview-markdown-wrapper h5,
.preview-markdown-wrapper h6 {
  color: var(--text-primary);
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  letter-spacing: 0;
  line-height: 1.35;
}

.preview-markdown-wrapper h1:first-child,
.preview-markdown-wrapper h2:first-child,
.preview-markdown-wrapper h3:first-child {
  margin-top: 0;
}

.preview-markdown-wrapper h1 {
  margin: 0 0 0.8em;
  padding-bottom: 0.35em;
  border-bottom: 1px solid var(--border-default);
  font-size: 1.75em;
  font-weight: 800;
}

.preview-markdown-wrapper h2 {
  margin: 1.8em 0 0.7em;
  padding-bottom: 0.28em;
  border-bottom: 1px solid var(--border-subtle);
  font-size: 1.42em;
  font-weight: 760;
}

.preview-markdown-wrapper h3 {
  margin: 1.5em 0 0.55em;
  font-size: 1.18em;
  font-weight: 720;
}

.preview-markdown-wrapper h4 {
  margin: 1.35em 0 0.45em;
  font-size: 1.06em;
  font-weight: 680;
}

.preview-markdown-wrapper h5,
.preview-markdown-wrapper h6 {
  margin: 1.1em 0 0.4em;
  color: var(--text-secondary);
  font-size: 0.96em;
  font-weight: 650;
}

.preview-markdown-wrapper p {
  margin: 0.78em 0;
}

.preview-markdown-wrapper p:first-child {
  margin-top: 0;
}

.preview-markdown-wrapper p:last-child {
  margin-bottom: 0;
}

.preview-markdown-wrapper strong {
  color: var(--text-primary);
  font-weight: 700;
}

.preview-markdown-wrapper em {
  font-style: italic;
}

.preview-markdown-wrapper del {
  opacity: 0.62;
  text-decoration: line-through;
}

.preview-markdown-wrapper code {
  padding: 2px 6px;
  border-radius: var(--radius-xs);
  background: #eef6ff;
  color: #1f6fb8;
  font-family: 'JetBrains Mono', 'Cascadia Code', 'Fira Code', monospace;
  font-size: 0.88em;
  word-break: break-word;
}

.preview-markdown-wrapper pre {
  margin: 1.1em 0;
  overflow-x: auto;
  border: 1px solid rgba(30, 41, 59, 0.16);
  border-radius: var(--radius-sm);
  background: #182235;
  padding: 18px;
}

.preview-markdown-wrapper pre code {
  padding: 0;
  background: none;
  color: #e2e8f0;
  font-size: 0.86em;
  line-height: 1.7;
}

.preview-markdown-wrapper blockquote {
  margin: 1.1em 0;
  padding: 12px 16px;
  border-left: 3px solid var(--brand-primary);
  border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
  background: rgba(74, 144, 217, 0.06);
  color: var(--text-secondary);
}

.preview-markdown-wrapper blockquote p {
  margin: 0.35em 0;
}

.preview-markdown-wrapper ul,
.preview-markdown-wrapper ol {
  margin: 0.75em 0;
  padding-left: 1.55em;
}

.preview-markdown-wrapper ul {
  list-style: disc;
}

.preview-markdown-wrapper ol {
  list-style: decimal;
}

.preview-markdown-wrapper li {
  margin: 0.32em 0;
  padding-left: 0.12em;
}

.preview-markdown-wrapper table {
  display: block;
  width: 100%;
  margin: 1.25em 0;
  overflow-x: auto;
  border-collapse: collapse;
  font-size: 13px;
}

.preview-markdown-wrapper th,
.preview-markdown-wrapper td {
  border: 1px solid var(--border-default);
  padding: 9px 12px;
  text-align: left;
}

.preview-markdown-wrapper th {
  background: var(--surface-subtle);
  font-weight: 700;
  white-space: nowrap;
}

.preview-markdown-wrapper tr:nth-child(even) td {
  background: rgba(248, 250, 252, 0.72);
}

.preview-markdown-wrapper a {
  color: var(--brand-primary-dark);
  font-weight: 650;
  text-decoration: none;
  text-underline-offset: 3px;
}

.preview-markdown-wrapper a:hover {
  text-decoration: underline;
}

.preview-markdown-wrapper img {
  max-width: 100%;
  height: auto;
  margin: 0.9em 0;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
}

.preview-markdown-wrapper hr {
  margin: 1.6em 0;
  border: none;
  border-top: 1px solid var(--border-default);
}

.preview-markdown-wrapper input[type="checkbox"] {
  margin-right: 0.45em;
  accent-color: var(--brand-primary);
  vertical-align: middle;
}

.preview-markdown-wrapper kbd {
  padding: 1px 6px;
  border: 1px solid var(--border-default);
  border-bottom-width: 2px;
  border-radius: var(--radius-xs);
  background: var(--surface-muted);
  font-family: 'JetBrains Mono', 'Cascadia Code', monospace;
  font-size: 0.82em;
}

/* ── xlsx 电子表格式预览（SheetJS 回退） ── */
.preview-markdown .xlsx-wrap {
  overflow-x: auto;
  margin: 1.4em 0;
}

.preview-markdown .xlsx-wrap table {
  display: table;
  width: auto;
  min-width: 100%;
  font-size: 13px;
}

.preview-markdown .xlsx-wrap th,
.preview-markdown .xlsx-wrap td {
  white-space: nowrap;
}

.preview-markdown .xlsx-wrap thead th {
  position: sticky;
  top: 0;
  z-index: 1;
}

/* ── xlsx（SheetJS 渲染）多表预览 ── */
.preview-markdown .xlsx-sheets {
  display: flex;
  flex-direction: column;
  gap: 28px;
}

.preview-markdown .xlsx-sheet-title {
  margin: 0 0 0.6em;
  font-size: 1.05em;
  font-weight: 700;
  color: var(--text-primary);
}

.preview-markdown .xlsx-sheets table {
  display: table;
  width: auto;
  min-width: 100%;
  font-size: 13px;
}

.preview-markdown .xlsx-sheets th,
.preview-markdown .xlsx-sheets td {
  white-space: nowrap;
}

.preview-markdown .xlsx-sheets thead th {
  position: sticky;
  top: 0;
  z-index: 1;
}

.preview-markdown .xlsx-truncated {
  margin: 0.6em 0 0;
  color: var(--text-muted);
  font-size: 12px;
}

/* ── pptx 卡片式幻灯片 ── */
.preview-markdown .pptx-slide {
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  background: var(--surface-white);
  box-shadow: var(--shadow-sm);
  padding: 18px 22px;
  margin: 1.2em 0;
}

.preview-markdown .pptx-slide h2 {
  margin-top: 0;
  padding-bottom: 0;
  border-bottom: none;
  font-size: 1.15em;
}

.preview-markdown .pptx-slide p {
  margin: 0.45em 0;
}
</style>
