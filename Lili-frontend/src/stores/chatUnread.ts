import { defineStore } from 'pinia'
import { fetchChatUnread } from '@/api/chatroom'

interface ChatUnreadState {
  /** 各群组未读数映射；未记录的群组视为 0 */
  unreadMap: Record<number, number>
  /** 轮询定时器 ID */
  timer: ReturnType<typeof setInterval> | null
  /** 当前是否正在拉取 */
  loading: boolean
}

const POLL_INTERVAL_MS = 10000

export const useChatUnreadStore = defineStore('chatUnread', {
  state: (): ChatUnreadState => ({
    unreadMap: {},
    timer: null,
    loading: false,
  }),

  getters: {
    /** 所有群组未读总数 */
    totalUnread(state): number {
      return Object.values(state.unreadMap).reduce((sum, n) => sum + (n > 0 ? n : 0), 0)
    },

    /** 获取指定群组的未读数 */
    unreadByGroup() {
      return (groupId: number | null | undefined): number => {
        if (groupId == null) return 0
        return this.unreadMap[groupId] ?? 0
      }
    },
  },

  actions: {
    /** 从后端刷新未读数 */
    async loadUnread(): Promise<void> {
      if (this.loading) return
      this.loading = true
      try {
        const map = await fetchChatUnread()
        this.unreadMap = { ...map }
      } catch (e) {
        console.warn('[chatUnread] 获取未读数失败:', (e as Error).message)
      } finally {
        this.loading = false
      }
    },

    /** 将指定群组的未读数清零 */
    clearGroup(groupId: number | null | undefined): void {
      if (groupId == null) return
      if (this.unreadMap[groupId] !== undefined) {
        const next = { ...this.unreadMap }
        delete next[groupId]
        this.unreadMap = next
      }
    },

    /** 增加指定群组的未读数（收到 SSE 新消息时调用） */
    increment(groupId: number | null | undefined, delta = 1): void {
      if (groupId == null || delta <= 0) return
      this.unreadMap = {
        ...this.unreadMap,
        [groupId]: (this.unreadMap[groupId] ?? 0) + delta,
      }
    },

    /** 启动轮询 */
    startPolling(): void {
      this.stopPolling()
      void this.loadUnread()
      this.timer = setInterval(() => {
        void this.loadUnread()
      }, POLL_INTERVAL_MS)
    },

    /** 停止轮询 */
    stopPolling(): void {
      if (this.timer != null) {
        clearInterval(this.timer)
        this.timer = null
      }
    },

    /** 重置状态 */
    reset(): void {
      this.stopPolling()
      this.unreadMap = {}
      this.loading = false
    },
  },
})
