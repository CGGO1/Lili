import http from './http'
import type { ApiResponse } from './http'

// ─────────────────────────────────────────────
// 类型定义（对应后端 monitor 包 VO）
// ─────────────────────────────────────────────

/** 中间件/基础设施组件状态 */
export interface InfraComponent {
  key: string
  name: string
  category: string
  endpoint: string
  /** UP / DOWN / DEGRADED */
  status: string
  latencyMs: number | null
  metrics: Record<string, unknown>
  message: string | null
}

/** 单个 Milvus collection 的向量监控 */
export interface VectorCollection {
  name: string
  entityCount: number | null
  dimension: number | null
  indexType: string | null
  indexState: string | null
  message: string | null
}

/** 监控总览 */
export interface MonitorOverview {
  totalComponents: number
  upComponents: number
  downComponents: number
  collectionCount: number
  totalVectors: number
  components: InfraComponent[]
  collections: VectorCollection[]
}

/** Agent 调用按工具模式分组统计 */
export interface AgentToolModeStat {
  toolMode: string
  calls: number
  successRate: number
  avgLatencyMs: number | null
  totalToolCalls: number
}

/** Agent 近期失败记录 */
export interface AgentRecentFailure {
  endpoint: string
  errorMessage: string | null
  occurredAt: string | null
}

/** Agent 功能监控总览 */
export interface AgentMonitor {
  totalCalls: number
  successCalls: number
  failedCalls: number
  successRate: number
  avgLatencyMs: number | null
  totalToolCalls: number
  avgToolCallsPerCall: number
  byToolMode: AgentToolModeStat[]
  recentFailures: AgentRecentFailure[]
}

/** 匹配分数区间分布项 */
export interface MatchScoreBucket {
  range: string
  count: number
}

/** 检索匹配度监控总览 */
export interface MatchMonitor {
  totalRetrievals: number
  recallHitCount: number
  recallHitRate: number
  avgLatencyMs: number | null
  avgTopScore: number | null
  avgScore: number | null
  evidenceLevelDistribution: Record<string, number>
  sourceDistribution: Record<string, number>
  scoreBuckets: MatchScoreBucket[]
  recentLowMatch: Array<{
    groupId: number | null
    topScore: number | null
    evidenceLevel: string | null
    occurredAt: string | null
  }>
}

// ─────────────────────────────────────────────
// API 函数
// ─────────────────────────────────────────────

/** 中间件/基础设施健康总览 */
export async function fetchInfrastructure(): Promise<InfraComponent[]> {
  const { data } = await http.get<ApiResponse<InfraComponent[]>>('/admin/monitor/infrastructure')
  return unwrap(data, '加载中间件状态失败')
}

/** 向量监控：Milvus collection 列表 */
export async function fetchVectorCollections(): Promise<VectorCollection[]> {
  const { data } = await http.get<ApiResponse<VectorCollection[]>>('/admin/monitor/vector')
  return unwrap(data, '加载向量监控失败')
}

/** 监控中心一屏聚合 */
export async function fetchMonitorOverview(): Promise<MonitorOverview> {
  const { data } = await http.get<ApiResponse<MonitorOverview>>('/admin/monitor/overview')
  return unwrap(data, '加载监控总览失败')
}

/** Agent 功能监控 */
export async function fetchAgentMonitor(days = 7): Promise<AgentMonitor> {
  const { data } = await http.get<ApiResponse<AgentMonitor>>('/admin/monitor/agent', { params: { days } })
  return unwrap(data, '加载 Agent 监控失败')
}

/** 检索匹配度监控 */
export async function fetchMatchMonitor(days = 7): Promise<MatchMonitor> {
  const { data } = await http.get<ApiResponse<MatchMonitor>>('/admin/monitor/match', { params: { days } })
  return unwrap(data, '加载匹配度监控失败')
}

function unwrap<T>(payload: ApiResponse<T>, fallback: string): T {
  if (!payload.success) {
    throw new Error(payload.message ?? fallback)
  }
  return payload.data
}
