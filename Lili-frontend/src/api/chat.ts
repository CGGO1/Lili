import http from './http'
import type { ApiResponse } from './http'

// ─────────────────────────────────────────────
// 类型定义
// ─────────────────────────────────────────────

/** 可选对话模型（对应后端 ChatModelProperties.ModelOption） */
export interface ChatModelOption {
  /** 传给后端的模型标识，需与后端 yml 配置的模型名一致 */
  id: string
  /** 下拉框展示名称 */
  label: string
  /** 是否在前端模型选择器中隐藏（视觉模型保留在白名单内但不对用户展示） */
  hidden?: boolean
}

/** 模型列表响应（对应后端 ChatModelController.ChatModelListVO） */
export interface ChatModelList {
  /** 默认模型 ID */
  defaultModel: string
  /** 可选模型列表，按后端 yml 配置顺序 */
  models: ChatModelOption[]
}

// ─────────────────────────────────────────────
// API
// ─────────────────────────────────────────────

/**
 * 获取当前可用的对话模型列表。
 *
 * 用于知识库问答页与 AI 助手页的模型选择器。
 */
export async function fetchChatModels(): Promise<ChatModelList> {
  const { data } = await http.get<ApiResponse<ChatModelList>>('/chat/models')
  return data.data
}
