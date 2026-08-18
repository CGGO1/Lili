import http, { type ApiResponse } from './http'
import type { ChatMediaItem } from '@/types/media'

// ─────────────────────────────────────────────
// 类型定义
// ─────────────────────────────────────────────

/**
 * 引用来源条目
 * 对应后端 CitationItem（嵌套在 AskQuestionResponse 中）
 */
export interface CitationItem {
  /** 引用文档的 ID，可能为 null（跨库引用或来源丢失时） */
  documentId: number | null
  /** 引用文档块（Chunk）的 ID，可能为 null */
  chunkId: number | null
  /** 引用文档块在文档中的索引，可能为 null */
  chunkIndex: number | null
  /** 来源文档文件名 */
  fileName: string
  /** 相关度得分（0~1，越高越相关） */
  score: number
  /** 引用文本片段（摘录），可能为 null */
  snippet: string | null
}

export interface EvidenceSnippet {
  evidenceId: string | null
  chunkId: number | null
  chunkIndex: number | null
  startChunkIndex: number | null
  endChunkIndex: number | null
  score: number
  retrievalSource: string
  snippet: string | null
}

export interface DocumentEvidenceGroup {
  documentId: number | null
  fileName: string
  evidenceCount: number
  topScore: number
  retrievalSources: string[]
  snippets: EvidenceSnippet[]
}

export interface EvidenceOverview {
  documentCount: number
  evidenceCount: number
  coverageMode: string
  groups: DocumentEvidenceGroup[]
  warnings: string[]
}

/**
 * 问答请求参数
 * 对应后端 AskQuestionRequest
 */
export interface AskQuestionPayload {
  /** 在哪个群组的知识库范围内提问 */
  groupId: number
  /** 用户问题文本 */
  question: string
  /** 所属会话 ID，可选；不传时后端自动创建新会话 */
  sessionId?: number
  /** 本次问答使用的对话模型 ID，可选；不传时后端使用默认模型 */
  model?: string
  /** 用户上传的图片代理 URL 列表，可选；携带后后端自动切换视觉模型理解 */
  imageUrls?: string[]
  /** 用户上传的媒体列表（图片/视频/文件，带类型），可选；一次只能一种类型 */
  media?: ChatMediaItem[]
}

/** QA 会话列表项（对应后端 QaSessionListItemVO） */
export interface QaSessionListItem {
  id: number
  title: string
  groupId: number
  lastMessageAt: string | null
}

/** QA 会话详情（对应后端 QaSessionDetailVO） */
export interface QaSessionDetail {
  id: number
  title: string
  status: string
  groupId: number
  lastMessageAt: string | null
  createdAt: string
}

/**
 * 问答响应结果
 * 对应后端 AskQuestionResponse
 *
 * 注意：此接口后端不走 ApiResponse 包装，直接返回 AskQuestionResponse。
 */
export interface AskQuestionResponse {
  /** 是否成功回答了问题（检索到有效证据并生成了回答） */
  answered: boolean
  /** 回答内容，未能回答时为 null */
  answer: string | null
  /**
   * 拒答原因码（answered 为 false 时有值），例如：
   * - NO_EVIDENCE：未检索到相关文档
   * - LOW_CONFIDENCE：检索到文档但置信度不足
   */
  reasonCode: string | null
  /** 拒答原因描述（人类可读文本），answered 为 false 时有值 */
  reasonMessage: string | null
  /** 引用来源列表（支持答案溯源） */
  citations: CitationItem[]
  evidenceOverview: EvidenceOverview | null
  recordId: number | null
}

/**
 * 前端展示用的消息角色
 */
export type QaRole = 'user' | 'assistant'

/**
 * 前端展示用的一条消息（提问或回答）。
 *
 * 注意：这是「视图层」类型，与服务端 QaRecordDetail 不同——
 * 一条服务端记录会被展开成「用户提问 + 助手回答」两条 QaMessage。
 * 会话状态改为组件级 ref 后（对齐 AI 助手模型），此类型作为纯展示契约，
 * 不再依赖任何模块级全局单例。
 */
export interface QaMessage {
  id: string
  role: QaRole
  content: string
  /** 用户消息携带的图片代理 URL 列表 */
  images?: string[]
  /** 用户消息携带的媒体列表（图片/视频/文件，带类型） */
  media?: ChatMediaItem[]
  createdAt: number
  pending?: boolean
  answered?: boolean
  reasonCode?: string | null
  reasonMessage?: string | null
  citations?: CitationItem[]
  evidenceOverview?: EvidenceOverview | null
  recordId?: number | null
}

/**
 * 流式问答事件处理器
 * 对应 SSE 推送的三种事件类型
 */
export interface QaStreamHandlers {
  /** 接收到大模型生成的文本片段 */
  onToken: (text: string) => void
  /** 流式回答结束后接收到的引用来源列表 */
  onCitations: (citations: CitationItem[]) => void
  onEvidenceOverview?: (overview: EvidenceOverview | null) => void
  /** 发生错误时回调 */
  onError: (message: string) => void
  onRecord?: (recordId: number) => void
  /** 可用于中断流式连接的 AbortSignal */
  signal?: AbortSignal
}

export interface QaRecordListQuery {
  groupId?: number
  answered?: boolean
  page?: number
  pageSize?: number
}

export interface QaRecordListItem {
  id: number
  userId: number
  groupId: number
  question: string
  answered: boolean
  answerPreview: string
  reasonCode: string | null
  evidenceLevel: string | null
  citationCount: number
  latencyMs: number
  createdAt: string
}

export interface QaRecordCitation {
  documentId: number | null
  documentVersionId: number | null
  chunkId: number | null
  chunkIndex: number | null
  startChunkIndex: number | null
  endChunkIndex: number | null
  fileName: string
  score: number | null
  retrievalSource: string | null
  vectorScore: number | null
  keywordScore: number | null
  hybridScore: number | null
  snippet: string | null
}

export interface QaRecordDetail {
  id: number
  userId: number
  groupId: number
  question: string
  answer: string | null
  answered: boolean
  reasonCode: string | null
  reasonMessage: string | null
  evidenceLevel: string | null
  citationCount: number
  promptTokens: number
  completionTokens: number
  totalTokens: number
  isEstimated: boolean
  latencyMs: number
  modelName: string | null
  endpoint: string
  success: boolean
  errorMessage: string | null
  createdAt: string
  evidenceOverview: EvidenceOverview | null
  citations: QaRecordCitation[]
}

export interface QaRecordPage {
  items: QaRecordListItem[]
  total: number
  page: number
  pageSize: number
}

// ─────────────────────────────────────────────
// API 函数
// ─────────────────────────────────────────────

/**
 * 在指定群组知识库中提问
 *
 * POST /api/qa/ask
 *
 * 后端执行：权限校验 → 查询规划 → 混合检索 → 证据评估 → LLM 生成回答 → 引用组装。
 *
 * 注意：此接口后端直接返回 AskQuestionResponse，不走 ApiResponse 包装。
 * HTTP 请求错误（如 4xx/5xx）由 Axios 拦截器统一处理。
 *
 * @param payload 问答请求参数（groupId + question）
 * @returns 问答结果，包含回答内容或拒答原因及引用来源
 */
export async function askQuestion(payload: AskQuestionPayload): Promise<AskQuestionResponse> {
  const { data } = await http.post<AskQuestionResponse>('/qa/ask', payload)

  return {
    answered: data.answered,
    answer: data.answer ?? null,
    reasonCode: data.reasonCode ?? null,
    reasonMessage: data.reasonMessage ?? null,
    citations: data.citations ?? [],
    evidenceOverview: data.evidenceOverview ?? null,
    recordId: data.recordId ?? null,
  }
}

export async function listQaRecords(query: QaRecordListQuery = {}): Promise<QaRecordPage> {
  const { data } = await http.get<ApiResponse<QaRecordPage>>('/qa/records', { params: query })
  return data.data
}

export async function getQaRecord(recordId: number): Promise<QaRecordDetail> {
  const { data } = await http.get<ApiResponse<QaRecordDetail>>(`/qa/records/${recordId}`)
  return data.data
}

export async function deleteQaRecord(recordId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<null>>(`/qa/records/${recordId}`)
  if (!data.success) {
    throw new Error(data.message ?? '删除历史会话失败')
  }
}

// ─────────────────────────────────────────────
// API 函数 —— 会话管理（仿 AI 助手会话模型）
// ─────────────────────────────────────────────

/**
 * 获取当前用户的 QA 会话列表。
 *
 * GET /api/qa/sessions
 *
 * 后端直接返回数组（非 ApiResponse 包裹），按最后消息时间降序排列。
 *
 * @returns 会话简要信息列表
 */
export async function fetchQaSessions(): Promise<QaSessionListItem[]> {
  const { data } = await http.get<QaSessionListItem[]>('/qa/sessions')
  return data
}

/**
 * 创建新的 QA 会话。
 *
 * POST /api/qa/sessions?groupId=
 *
 * @param groupId 关联的知识库群组 ID
 * @returns 创建成功的会话详情
 */
export async function createQaSession(groupId: number): Promise<QaSessionDetail> {
  const { data } = await http.post<ApiResponse<QaSessionDetail>>('/qa/sessions', null, {
    params: { groupId },
  })
  if (!data.success || data.data == null) {
    throw new Error(data.message ?? '创建会话失败')
  }
  return data.data
}

/**
 * 重命名 QA 会话。
 *
 * PATCH /api/qa/sessions/{sessionId}
 *
 * @param sessionId 会话 ID
 * @param title 新标题
 * @returns 更新后的会话详情
 */
export async function renameQaSession(sessionId: number, title: string): Promise<QaSessionDetail> {
  const { data } = await http.patch<ApiResponse<QaSessionDetail>>(`/qa/sessions/${sessionId}`, { title })
  if (!data.success || data.data == null) {
    throw new Error(data.message ?? '重命名会话失败')
  }
  return data.data
}

/**
 * 删除指定 QA 会话（级联删除其下的问答记录）。
 *
 * DELETE /api/qa/sessions/{sessionId}
 *
 * @param sessionId 会话 ID
 */
export async function deleteQaSession(sessionId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<null>>(`/qa/sessions/${sessionId}`)
  if (!data.success) {
    throw new Error(data.message ?? '删除会话失败')
  }
}

/**
 * 获取指定会话下的全部问答记录（按创建时间升序）。
 *
 * GET /api/qa/sessions/{sessionId}/records
 *
 * 后端直接返回数组（非 ApiResponse 包裹），用于恢复多轮对话。
 *
 * @param sessionId 会话 ID
 * @returns 该会话下的 QA 记录详情列表
 */
export async function fetchQaSessionRecords(sessionId: number): Promise<QaRecordDetail[]> {
  const { data } = await http.get<QaRecordDetail[]>(`/qa/sessions/${sessionId}/records`)
  return data
}

/**
 * 流式提问（SSE）
 *
 * POST /api/qa/stream-ask
 *
 * 通过 Fetch API 建立 SSE 连接，后端逐 token 推送大模型生成的文本增量。
 * 使用 AbortSignal 可在需要时中断流。
 *
 * SSE 事件格式：
 * - event: token   → data: 文本片段
 * - event: citations → data: JSON 序列化的 CitationItem 数组
 * - event: error   → data: {"message": "..."}
 *
 * @param payload 问答请求参数（groupId + question）
 * @param handlers 事件处理器：onToken / onCitations / onError + 可选的 signal
 */
export async function streamAskQuestion(
  payload: AskQuestionPayload,
  accessToken: string,
  handlers: QaStreamHandlers,
): Promise<void> {
  const baseUrl = (import.meta.env.VITE_API_BASE_URL ?? '/api').replace(/\/$/, '')
  const response = await fetch(`${baseUrl}/qa/stream-ask`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: `Bearer ${accessToken}`,
    },
    body: JSON.stringify(payload),
    signal: handlers.signal,
  })

  if (!response.ok || response.body == null) {
    const message = await response.text().catch(() => '流式问答请求失败')
    throw new Error(message || '流式问答请求失败')
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''

  while (true) {
    const { done, value } = await reader.read()
    if (done) {
      break
    }
    buffer += decoder.decode(value, { stream: true })
    let separatorIndex = buffer.indexOf('\n\n')
    while (separatorIndex >= 0) {
      const rawEvent = buffer.slice(0, separatorIndex)
      buffer = buffer.slice(separatorIndex + 2)
      dispatchQaSseEvent(rawEvent, handlers)
      separatorIndex = buffer.indexOf('\n\n')
    }
  }
}

// ─────────────────────────────────────────────
// 内部工具函数
// ─────────────────────────────────────────────

/**
 * 解析并分发单条 QA SSE 事件
 *
 * SSE 原始格式示例：
 * ```
 * event: token
 * data: 这是一段文本
 * ```
 * ```
 * event: citations
 * data: [{"documentId":1,...}]
 * ```
 * ```
 * event: error
 * data: {"message":"错误描述"}
 * ```
 *
 * @param rawEvent 单条 SSE 原始字符串（不含末尾

），可能包含 \r
 或

 * @param handlers 事件处理器
 */
function dispatchQaSseEvent(rawEvent: string, handlers: QaStreamHandlers): void {
  const lines = rawEvent.split(/\r?\n/)
  let eventName = ''
  const dataLines: string[] = []

  for (const line of lines) {
    if (line.startsWith('event:')) {
      eventName = line.slice(6).trim()
      continue
    }
    if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trim())
    }
  }

  if (dataLines.length === 0) {
    return
  }

  const rawData = dataLines.join('\n')

  switch (eventName) {
    case 'token':
      handlers.onToken(rawData)
      break
    case 'citations': {
      try {
        const citations = JSON.parse(rawData) as CitationItem[]
        handlers.onCitations(citations)
      } catch {
        handlers.onCitations([])
      }
      break
    }
    case 'evidence-overview': {
      try {
        handlers.onEvidenceOverview?.(JSON.parse(rawData) as EvidenceOverview)
      } catch {
        handlers.onEvidenceOverview?.(null)
      }
      break
    }
    case 'error': {
      try {
        const parsed = JSON.parse(rawData) as { message?: string }
        handlers.onError(parsed.message ?? '流式问答服务内部错误')
      } catch {
        handlers.onError(rawData)
      }
      break
    }
    case 'record': {
      try {
        const parsed = JSON.parse(rawData) as { recordId?: number }
        if (typeof parsed.recordId === 'number') {
          handlers.onRecord?.(parsed.recordId)
        }
      } catch {
        // Ignore malformed record events; answer delivery is already complete.
      }
      break
    }
    default:
      break
  }
}
