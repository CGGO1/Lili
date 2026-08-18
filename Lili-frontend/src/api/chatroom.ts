import http, { type ApiResponse } from './http'
import { useAuthStore } from '@/stores/auth'
import type { ChatMediaItem } from '@/types/media'

// ─────────────────────────────────────────────
// 类型定义
// ─────────────────────────────────────────────

/**
 * 群聊消息
 * 对应后端 ChatMessageVO
 */
export interface ChatMessage {
  /** 消息 ID */
  id: number
  /** 所属群组 ID */
  groupId: number
  /** 发送者类型：USER（用户）/ BOT（AI 机器人 厘里） */
  senderType: 'USER' | 'BOT'
  /** 发送者用户 ID，BOT 为 null */
  senderUserId: number | null
  /** 发送者账号，BOT 为 null */
  senderCode: string | null
  /** 发送者显示名 */
  senderName: string
  /** 消息正文 */
  content: string
  /** 消息携带的图片代理 URL 列表（无图片为空数组） */
  imageUrls?: string[]
  /** 消息携带的媒体列表（图片/视频/文件，带类型） */
  media?: ChatMediaItem[]
  /** 引用的消息 ID，无引用为 null */
  quotedMessageId: number | null
  /** 被引用消息的正文（快照），无引用为 null */
  quotedContent: string | null
  /** 被引用消息的发送者显示名，无引用为 null */
  quotedSenderName: string | null
  /** 是否已撤回（后端软删除标记） */
  deleted: boolean
  /** 创建时间（ISO 字符串，如 2026-08-06T14:30:00） */
  createdAt: string
  /** 是否为当前用户发送 */
  isOwn: boolean
  /** 当前用户是否可撤回（本人或群主） */
  canDelete: boolean
  /** 是否来自 AI 机器人 厘里 */
  isBot: boolean
  /** 已读人数（不含发送者本人），仅自己发的消息有意义 */
  readCount?: number
}

/**
 * 已读回执事件（SSE read 事件）
 */
export interface ChatReadEvent {
  /** 消息 ID */
  messageId: number
  /** 最新已读人数 */
  readCount: number
}

/**
 * 发送群聊消息请求参数
 * 对应后端创建消息请求体
 */
export interface SendChatMessagePayload {
  /** 消息正文 */
  content: string
  /** 消息携带的图片代理 URL 列表，可选 */
  imageUrls?: string[]
  /** 消息携带的媒体列表（图片/视频/文件，带类型），可选；一次只能一种类型 */
  media?: ChatMediaItem[]
  /** 引用/回复的目标消息 ID，无引用为 null */
  quotedMessageId: number | null
}

// ─────────────────────────────────────────────
// API 函数
// ─────────────────────────────────────────────

/**
 * 查询群聊消息（分页游标）
 *
 * GET /api/groups/{groupId}/chat/messages?before={id}&limit=50
 *
 * 返回按时间升序排列的消息数组；before 指定更早游标（消息 id）时返回该消息之前的历史。
 *
 * @param groupId 群组 ID
 * @param before 游标消息 ID（可选），用于加载更早的消息
 * @param limit 单次拉取条数，默认 50
 * @returns 消息列表（升序）
 */
export async function fetchChatMessages(
  groupId: number,
  before?: number,
  limit = 50,
): Promise<ChatMessage[]> {
  const params: Record<string, number> = { limit }
  if (typeof before === 'number') {
    params.before = before
  }
  const { data } = await http.get<ApiResponse<ChatMessage[]>>(
    `/groups/${groupId}/chat/messages`,
    { params },
  )
  if (!data.success) {
    throw new Error(data.message ?? '获取聊天记录失败')
  }
  return data.data ?? []
}

/**
 * 发送群聊消息
 *
 * POST /api/groups/{groupId}/chat/messages
 *
 * 若正文包含 "@厘里" 提及，后端会异步生成 BOT 回复并通过 SSE 广播，
 * 前端无需直接调用机器人接口。
 *
 * @param groupId 群组 ID
 * @param content 消息正文
 * @param quotedMessageId 引用/回复的目标消息 ID（可选），无引用传 null/undefined
 * @returns 创建成功的消息
 */
export async function sendChatMessage(
  groupId: number,
  content: string,
  quotedMessageId?: number | null,
  imageUrls?: string[],
  media?: ChatMediaItem[],
): Promise<ChatMessage> {
  const payload: SendChatMessagePayload = {
    content,
    imageUrls,
    media,
    quotedMessageId: quotedMessageId ?? null,
  }
  const { data } = await http.post<ApiResponse<ChatMessage>>(
    `/groups/${groupId}/chat/messages`,
    payload,
  )
  if (!data.success || !data.data) {
    throw new Error(data.message ?? '发送消息失败')
  }
  return data.data
}

/**
 * 撤回 / 删除群聊消息
 *
 * DELETE /api/groups/{groupId}/chat/messages/{messageId}
 *
 * 仅消息发送者或群主可操作。后端将消息标记为 deleted，并下发更新后的消息。
 *
 * @param groupId 群组 ID
 * @param messageId 要撤回的消息 ID
 */
export async function recallChatMessage(groupId: number, messageId: number): Promise<void> {
  const { data } = await http.delete<ApiResponse<null>>(
    `/groups/${groupId}/chat/messages/${messageId}`,
  )
  if (!data.success) {
    throw new Error(data.message ?? '撤回消息失败')
  }
}

/**
 * 上报消息已读（仅非发送者成员调用）
 *
 * POST /api/groups/{groupId}/chat/messages/{messageId}/read
 *
 * @param groupId 群组 ID
 * @param messageId 消息 ID
 * @returns 最新已读人数
 */
export async function markMessageRead(groupId: number, messageId: number): Promise<number> {
  const { data } = await http.post<ApiResponse<number>>(
    `/groups/${groupId}/chat/messages/${messageId}/read`,
  )
  if (!data.success) {
    throw new Error(data.message ?? '上报已读失败')
  }
  return data.data ?? 0
}

/**
 * 查询某条消息的已读成员显示名列表
 *
 * GET /api/groups/{groupId}/chat/messages/{messageId}/read-members
 *
 * @param groupId 群组 ID
 * @param messageId 消息 ID
 * @returns 已读成员显示名列表（按已读时间升序）
 */
export async function fetchReadMembers(groupId: number, messageId: number): Promise<string[]> {
  const { data } = await http.get<ApiResponse<string[]>>(
    `/groups/${groupId}/chat/messages/${messageId}/read-members`,
  )
  if (!data.success) {
    throw new Error(data.message ?? '获取已读成员失败')
  }
  return data.data ?? []
}

/**
 * 查询当前用户在每个群组的未读消息数。
 *
 * GET /api/chat/unread
 *
 * @returns 群组 ID 到未读条数的映射；无未读的群组不会出现在结果中
 */
export async function fetchChatUnread(): Promise<Record<number, number>> {
  const { data } = await http.get<ApiResponse<Record<number, number>>>('/chat/unread')
  if (!data.success) {
    throw new Error(data.message ?? '获取未读消息数失败')
  }
  return data.data ?? {}
}

/**
 * 将指定群组中所有非本人发送的消息标记为已读。
 *
 * POST /api/groups/{groupId}/chat/read-all
 *
 * @param groupId 群组 ID
 */
export async function markAllRead(groupId: number): Promise<void> {
  const { data } = await http.post<ApiResponse<null>>(`/groups/${groupId}/chat/read-all`)
  if (!data.success) {
    throw new Error(data.message ?? '标记已读失败')
  }
}

// ─────────────────────────────────────────────
// SSE 订阅（实时消息流）
// ─────────────────────────────────────────────

/**
 * 订阅群聊实时消息流（Server-Sent Events）
 *
 * GET /api/groups/{groupId}/chat/stream
 *
 * 通过 Fetch API + ReadableStream 建立 SSE 连接，逐个解析事件：
 * - `event: message`：一条 ChatMessageVO（JSON），回调 onMessage
 * - `event: read`：一条已读回执更新（JSON），回调 onRead
 *
 * 支持断线自动重连（指数退避，最多 6 次），使用 AbortController 支持中断。
 *
 * @param groupId 群组 ID
 * @param onMessage 收到新消息时的回调
 * @param onRead 收到已读回执更新时的回调（可选）
 * @returns 取消订阅函数（abort fetch + 停止重连）
 */
export function subscribeChat(
  groupId: number,
  onMessage: (msg: ChatMessage) => void,
  onRead?: (event: ChatReadEvent) => void,
): () => void {
  const authStore = useAuthStore()
  const accessToken = authStore.accessToken
  const baseUrl = (import.meta.env.VITE_API_BASE_URL ?? '/api').replace(/\/$/, '')
  const controller = new AbortController()
  let stopped = false
  let retries = 0

  const connect = () => {
    if (stopped) return
    void (async () => {
      try {
        const response = await fetch(`${baseUrl}/groups/${groupId}/chat/stream`, {
          method: 'GET',
          headers: {
            Accept: 'text/event-stream',
            ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
          },
          signal: controller.signal,
        })

        if (!response.ok || response.body == null) {
          const message = await response.text().catch(() => '')
          throw new Error(message || '建立聊天流失败')
        }

        // 连接成功后重置重试计数
        retries = 0
        const reader = response.body.getReader()
        const decoder = new TextDecoder('utf-8')
        let buffer = ''

        while (true) {
          const { done, value } = await reader.read()
          if (done) break
          buffer += decoder.decode(value, { stream: true })

          let separatorIndex = buffer.indexOf('\n\n')
          while (separatorIndex >= 0) {
            const rawEvent = buffer.slice(0, separatorIndex)
            buffer = buffer.slice(separatorIndex + 2)
            const parsed = parseChatSseEvent(rawEvent)
            if (parsed) {
              if (parsed.type === 'message') onMessage(parsed.data)
              else if (parsed.type === 'read' && onRead) onRead(parsed.data)
            }
            separatorIndex = buffer.indexOf('\n\n')
          }
        }
      } catch (err) {
        if (controller.signal.aborted || stopped) return
        console.warn('[chatroom] SSE 订阅中断，准备重连:', (err as Error).message)
      }

      // 断线重连（指数退避）
      if (stopped) return
      retries += 1
      if (retries <= 6) {
        const delay = Math.min(1000 * 2 ** (retries - 1), 15000)
        setTimeout(connect, delay)
      }
    })()
  }

  connect()

  return () => {
    stopped = true
    controller.abort()
  }
}

// ─────────────────────────────────────────────
// 内部工具函数
// ─────────────────────────────────────────────

/**
 * 解析单条 SSE 原始文本为带类型的事件（message 或 read）。
 * @param rawEvent 原始 SSE 字符串（不含末尾 \n\n）
 * @returns 解析后的事件，无法识别时返回 null
 */
function parseChatSseEvent(rawEvent: string):
  | { type: 'message'; data: ChatMessage }
  | { type: 'read'; data: ChatReadEvent }
  | null {
  const lines = rawEvent.split(/\r?\n/)
  let eventName = 'message'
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

  if (dataLines.length === 0) return null
  const json = dataLines.join('\n')
  try {
    const obj = JSON.parse(json)
    if (eventName === 'read') {
      return { type: 'read', data: obj as ChatReadEvent }
    }
    return { type: 'message', data: obj as ChatMessage }
  } catch {
    console.warn('[chatroom] SSE 数据解析失败:', json)
    return null
  }
}
