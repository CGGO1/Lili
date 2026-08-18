import http from './http'
import type { ApiResponse } from './http'

// ─────────────────────────────────────────────
// 类型定义（对应后端 graph 包模型）
// ─────────────────────────────────────────────

export interface GraphNode {
  id: string
  name: string
  type: string
  groupId: string
  /** 文档维度隔离：所属文档 ID（分组汇总节点为 null） */
  documentId?: number | null
  /** 文档维度隔离：所属文档文件名（按文件名命名图谱） */
  fileName?: string | null
}

export interface GraphLink {
  source: string
  target: string
  type: string
}

export interface GraphData {
  nodes: GraphNode[]
  links: GraphLink[]
}

export interface GraphStats {
  nodeCount: number
  relationCount: number
  nodeTypes: Record<string, number>
  relationTypes: Record<string, number>
}

/** 某协作小组下已生成图谱的文档（按文件名） */
export interface DocGraphInfo {
  documentId: number
  fileName: string
  nodeCount: number
}

// ─────────────────────────────────────────────
// API 函数
// ─────────────────────────────────────────────

/** 分组级汇总图谱（兼容旧数据，旧节点无 documentId） */
export async function fetchGraphData(groupId: string, limit = 200): Promise<GraphData> {
  const { data } = await http.get<ApiResponse<GraphData>>('/graph/query', {
    params: { groupId, limit },
  })
  return unwrap(data, '加载图谱失败')
}

export async function fetchGraphStats(groupId: string): Promise<GraphStats> {
  const { data } = await http.get<ApiResponse<GraphStats>>('/graph/stats', {
    params: { groupId },
  })
  return unwrap(data, '加载图谱统计失败')
}

/**
 * 查询某协作小组下某文档的图谱（按文件名命名的图谱）。
 * @param groupId 协作小组 ID
 * @param docId 文档 ID
 */
export async function fetchDocumentGraph(groupId: number, docId: number): Promise<GraphData> {
  const { data } = await http.get<ApiResponse<GraphData>>('/graph/document', {
    params: { groupId, docId },
  })
  return unwrap(data, '加载文档图谱失败')
}

/**
 * 列出某协作小组下已生成图谱的文档（按文件名，含节点数）。
 * @param groupId 协作小组 ID
 */
export async function fetchDocuments(groupId: number): Promise<DocGraphInfo[]> {
  const { data } = await http.get<ApiResponse<DocGraphInfo[]>>('/graph/documents', {
    params: { groupId },
  })
  return unwrap(data, '加载文档图谱列表失败')
}

/**
 * 手动触发生成（或重新生成）某文档的图谱：对该文档全文做 LLM 抽取。
 * @param docId 文档 ID
 * @param groupId 协作小组 ID
 */
export async function extractDocument(docId: number, groupId: number): Promise<GraphData> {
  // 生成图谱需要调 LLM 对文档全文做抽取，大文档可能耗时 10~60s，单独放宽到 2 分钟
  const { data } = await http.post<ApiResponse<GraphData>>(
    '/graph/extract-document',
    { docId, groupId },
    { timeout: 120000 }
  )
  return unwrap(data, '生成文档图谱失败')
}

/**
 * 异步触发某文档图谱生成：仅投递 MQ 事件，由后端消费者异步跑 LLM 抽取，立即返回。
 * 前端随后轮询 /document 获取结果，避免同步等待分钟级耗时。
 */
export async function triggerGraphGeneration(docId: number, groupId: number): Promise<void> {
  const { data } = await http.post<ApiResponse<void>>(
    '/graph/generate',
    { docId, groupId },
    { timeout: 10000 }
  )
  unwrap(data, '触发图谱生成失败')
}

export async function clearGraph(groupId: string): Promise<void> {
  const { data } = await http.delete<ApiResponse<void>>('/graph/clear', { params: { groupId } })
  unwrap(data, '清空失败')
}

function unwrap<T>(payload: ApiResponse<T>, fallback: string): T {
  if (!payload.success) {
    throw new Error(payload.message ?? fallback)
  }
  return payload.data
}
