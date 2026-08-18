import { marked, Renderer } from 'marked'

// ============================================================
// 安全 Markdown 渲染工具
// ------------------------------------------------------------
// 用途：QA 回答、AI 助手回复、聊天室消息、文档预览等所有
//       v-html 渲染入口统一走本工具，防止用户/模型内容中的
//       HTML 标签、事件属性与危险协议造成存储型 XSS。
// 策略：
//   1. 原始 HTML 一律转义为纯文本（marked renderer.html 覆盖）；
//   2. 链接/图片 URL 白名单校验（仅 http/https/mailto/相对路径）；
//   3. 输出前二次清洗：移除危险标签、事件属性与危险协议。
// ============================================================

marked.setOptions({ gfm: true, breaks: true })

const renderer = new Renderer()

/** 原始 HTML 一律转义，禁止把内容中的标签注入 DOM */
renderer.html = ({ text }) => escapeHtml(text ?? '')

/** 链接：仅允许安全协议，统一加 noopener */
renderer.link = ({ href, title, tokens }) => {
  const safeHref = sanitizeUrl(href)
  const text = tokens
    ? tokens.map((t) => (t as { raw?: string }).raw ?? '').join('')
    : safeHref
  const titleAttr = title ? ` title="${escapeAttr(title)}"` : ''
  return `<a href="${escapeAttr(safeHref)}"${titleAttr} target="_blank" rel="noopener noreferrer">${text}</a>`
}

/** 图片：仅允许安全协议 */
renderer.image = ({ href, title, text }) => {
  const safeSrc = sanitizeUrl(href)
  const titleAttr = title ? ` title="${escapeAttr(title)}"` : ''
  return `<img src="${escapeAttr(safeSrc)}" alt="${escapeAttr(text ?? '')}"${titleAttr} loading="lazy" />`
}

/**
 * 渲染 Markdown 为安全的 HTML。
 * 解析失败时回退为纯文本转义。
 */
export function renderMarkdownSafe(raw: string | null | undefined): string {
  const source = stripEmphasis(raw ?? '')
  if (!source.trim()) return ''
  try {
    return scrubHtml(marked.parse(source, { renderer }) as string)
  } catch {
    return escapeHtml(source)
  }
}

/** HTML 属性值转义 */
function escapeAttr(s: string): string {
  return s
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/** 纯文本转义 */
export function escapeHtml(s: string): string {
  return escapeAttr(s)
}

/**
 * 剥掉模型偶尔残留的 Markdown 强调标记（** 粗体、* 斜体、# 标题、
 * > 引用、` 代码），避免原样显示星号。
 */
function stripEmphasis(s: string): string {
  return s
    .replace(/\*\*(.+?)\*\*/g, '$1')
    .replace(/\*([^*\n]+)\*/g, '$1')
    .replace(/^(\s*)[*•]\s+/gm, '$1- ')
    .replace(/^#+\s+/gm, '')
    .replace(/^>\s+/gm, '')
    .replace(/`([^`\n]+)`/g, '$1')
    .trim()
}

/** 输出前二次清洗：危险标签、事件属性、危险协议 */
function scrubHtml(html: string): string {
  let out = html
    // 成对危险标签（含内部内容）
    .replace(
      /<\s*(script|style|iframe|object|embed|link|meta|base|form|input|button|textarea|select|svg)[\s\S]*?<\s*\/\s*\1\s*>/gi,
      '',
    )
    // 危险标签闭合
    .replace(/<\s*\/(script|style|iframe|object|embed|link|meta|base|form|input|button|textarea|select|svg)\s*>/gi, '')
    // 危险标签自闭合/未闭合
    .replace(/<\s*(script|style|iframe|object|embed|link|meta|base|form|input|button|textarea|select|svg)\b[^>]*>/gi, '')
    // 事件处理属性（未加引号的值在 & 处截断，避免误吞 HTML 实体如 &gt;）
    .replace(/\s+on\w+\s*=\s*("[^"]*"|'[^']*'|[^\s>&]+)/gi, '')

  // 危险协议（先做实体解码再判断，防 javas&#99;ript: 绕过）
  out = out.replace(/(href|src)\s*=\s*("([^"]*)"|'([^']*)')/gi, (match, attr: string, _q: string, dq?: string, sq?: string) => {
    const value = dq ?? sq ?? ''
    return isSafeUrl(value) ? match : `${attr}="#"`
  })
  return out
}

/** URL 白名单：http/https/mailto、站内相对路径（/ ./ ../ #） */
function isSafeUrl(raw: string): boolean {
  const value = (raw ?? '').trim()
  if (!value) return false
  const decoded = decodeHtmlEntities(value).toLowerCase()
  if (/^(javascript|vbscript|data|file)\s*:/i.test(decoded)) return false
  if (/^[a-z][a-z0-9+.-]*:/i.test(decoded)) {
    return /^(https?|mailto):/i.test(decoded)
  }
  return true
}

function sanitizeUrl(raw: string | null | undefined): string {
  const value = (raw ?? '').trim()
  if (!value) return '#'
  return isSafeUrl(value) ? value : '#'
}

/** 解码常见 HTML 实体（含数字/十六进制实体），用于协议检测 */
function decodeHtmlEntities(s: string): string {
  return s
    .replace(/&#x([0-9a-f]+);/gi, (_, hex: string) => safeCodePoint(parseInt(hex, 16)))
    .replace(/&#(\d+);/g, (_, dec: string) => safeCodePoint(parseInt(dec, 10)))
    .replace(/&quot;/gi, '"')
    .replace(/&amp;/gi, '&')
    .replace(/&lt;/gi, '<')
    .replace(/&gt;/gi, '>')
    .replace(/&nbsp;/gi, ' ')
}

function safeCodePoint(code: number): string {
  try {
    return String.fromCodePoint(code)
  } catch {
    return ''
  }
}
