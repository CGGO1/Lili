import http, { type ApiResponse } from './http'

/** 用户长期记忆条目（对应后端 AssistantUserMemoryVO） */
export interface AssistantUserMemoryItem {
  /** 记忆条目主键 */
  id: number
  /** 类别：FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT */
  category: string
  /** 记忆内容 */
  content: string
  /** 置信度 0~1 */
  confidence: number | null
  /** 条目版本（同一内容重复确认递增） */
  version: number | null
  /** 最近一次被召回确认的时间 */
  lastReinforcedAt: string | null
  /** 创建时间 */
  createdAt: string | null
  /** 来源会话 ID */
  sourceSessionId: number | null
}

/** 用户长期记忆分页结果（对应后端 AssistantMemoryPageVO） */
export interface AssistantMemoryPage {
  items: AssistantUserMemoryItem[]
  total: number
}

/** 群组长期记忆条目（对应后端 AssistantGroupMemoryVO） */
export interface AssistantGroupMemoryItem {
  /** 记忆条目主键 */
  id: number
  /** 所属知识库组 ID */
  groupId: number
  /** 类别：FACT | PREFERENCE | CONSTRAINT | WORK_CONTEXT */
  category: string
  /** 记忆内容 */
  content: string
  /** 置信度 0~1 */
  confidence: number | null
  /** 条目版本 */
  version: number | null
  /** 最近确认时间 */
  lastReinforcedAt: string | null
  /** 创建时间 */
  createdAt: string | null
  /** 来源会话 ID */
  sourceSessionId: number | null
}

/**
 * 分页查询当前用户的长期记忆列表
 *
 * GET /api/assistant/memories?page=&size=
 *
 * @param page 页码，从 1 开始
 * @param size 每页条数
 * @returns 分页结果（按置信度和最近确认时间降序）
 */
export async function fetchAssistantMemories(page = 1, size = 50): Promise<AssistantMemoryPage> {
  const { data } = await http.get<AssistantMemoryPage>('/assistant/memories', {
    params: { page, size },
  })
  return data
}

/**
 * 删除当前用户的一条长期记忆（软删除）
 *
 * DELETE /api/assistant/memories/{id}
 *
 * @param id 记忆条目主键
 */
export async function deleteAssistantMemory(id: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<null>>(`/assistant/memories/${id}`)
  if (!data.success) {
    throw new Error(data.message ?? '删除记忆失败')
  }
}

/**
 * 查询指定群组的沉淀知识（需为群组成员）
 *
 * GET /api/assistant/memories/groups?groupId=
 *
 * 后端直接返回数组。
 *
 * @param groupId 知识库组 ID
 * @returns 群组记忆条目列表
 */
export async function fetchAssistantGroupMemories(groupId: number): Promise<AssistantGroupMemoryItem[]> {
  const { data } = await http.get<AssistantGroupMemoryItem[]>('/assistant/memories/groups', {
    params: { groupId },
  })
  return data
}

/**
 * 删除一条群组沉淀知识（需为群组 OWNER 或系统管理员）
 *
 * DELETE /api/assistant/memories/groups/{id}
 *
 * @param id 记忆条目主键
 */
export async function deleteAssistantGroupMemory(id: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<null>>(`/assistant/memories/groups/${id}`)
  if (!data.success) {
    throw new Error(data.message ?? '删除群组记忆失败')
  }
}
