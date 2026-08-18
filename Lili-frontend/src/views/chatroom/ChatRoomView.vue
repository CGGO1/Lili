<script setup lang="ts">
import { ref, computed, reactive, onMounted, onBeforeUnmount, nextTick, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchGroups, fetchGroupMembers, type GroupItem, type GroupMemberItem } from '@/api/group'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import {
  fetchChatMessages,
  sendChatMessage,
  recallChatMessage,
  markMessageRead,
  fetchReadMembers,
  fetchChatUnread,
  markAllRead,
  subscribeChat,
  type ChatMessage,
  type ChatReadEvent,
} from '@/api/chatroom'
import { useChatUnreadStore } from '@/stores/chatUnread'
import { uploadChatMedia } from '@/api/assistant'
import { useChatMediaPicker, type PendingMedia } from '@/composables/useChatMediaPicker'
import { renderMarkdownSafe } from '@/utils/markdown'

const appStore = useAppStore()
const authStore = useAuthStore()
const chatUnreadStore = useChatUnreadStore()

// ── 未读标记 ──
// 刚加载完消息后的短暂窗口内，程序化滚动到底部不应触发"已读"，否则徽章一闪即灭
let justLoaded = false
let readMarkTimer: ReturnType<typeof setTimeout> | null = null

async function markGroupRead(groupId: number | null) {
  if (groupId == null) return
  try {
    await markAllRead(groupId)
    chatUnreadStore.clearGroup(groupId)
  } catch {
    // 失败忽略，下次轮询会自动修正
  }
}

function scheduleMarkGroupRead(groupId: number | null) {
  if (groupId == null) return
  if (readMarkTimer) clearTimeout(readMarkTimer)
  readMarkTimer = setTimeout(() => {
    readMarkTimer = null
    void markGroupRead(groupId)
  }, 800)
}

function mediaFileName(url: string): string {
  const decoded = decodeURIComponent(url.split('?')[0] ?? '')
  const idx = decoded.lastIndexOf('/')
  return idx >= 0 ? decoded.slice(idx + 1) : decoded
}

// ── 群组 ──
const groups = ref<GroupItem[]>([])
const groupSearch = ref('')
const selectedGroupId = ref<number | null>(null)
const selectedGroup = computed(
  () => groups.value.find((g) => g.groupId === selectedGroupId.value) ?? null,
)

const filteredGroups = computed(() => {
  const kw = groupSearch.value.trim().toLowerCase()
  if (!kw) return groups.value
  return groups.value.filter((g) => g.groupName.toLowerCase().includes(kw))
})

// ── 成员 ──
const members = ref<GroupMemberItem[]>([])
const memberSearch = ref('')
const showMemberSidebar = ref(true)

const botMember: GroupMemberItem = {
  userId: -1,
  userCode: 'lili-bot',
  displayName: '厘里',
  role: 'BOT',
}

const allMembers = computed(() => [botMember, ...members.value])

const filteredMembers = computed(() => {
  const kw = memberSearch.value.trim().toLowerCase()
  if (!kw) return allMembers.value
  return allMembers.value.filter((m) => m.displayName.toLowerCase().includes(kw))
})

const owner = computed(() => members.value.find((m) => m.role === 'OWNER'))
const currentMember = computed(() =>
  members.value.find((m) => m.userId === authStore.currentUser?.userId),
)
const isOwner = computed(() => currentMember.value?.role === 'OWNER')

// ── 消息 ──
const messages = ref<ChatMessage[]>([])
const loading = ref(false)
const loadingMore = ref(false)
const hasMore = ref(true)
const sending = ref(false)

// ── 滚动 / 未读 ──
const scroller = ref<HTMLElement | null>(null)
const atBottom = ref(true)
const unreadCount = ref(0)

// ── 已读回执 ──
const readReported = new Set<number>()
const readMembersMap = reactive<Record<number, string[]>>({})
const expandedReadMsgId = ref<number | null>(null)

// ── 引用回复 ──
const replyTarget = ref<ChatMessage | null>(null)

// ── 机器人"正在输入"指示 ──
const botTyping = ref(false)
let botTimer: ReturnType<typeof setTimeout> | null = null

// ── SSE 订阅句柄 ──
let unsubscribe: (() => void) | null = null

// ── 已读人数校准定时器（SSE read 事件漏推时的兜底，无需刷新即可看到「X人已读」）──
let readPollTimer: ReturnType<typeof setInterval> | null = null
const READ_POLL_INTERVAL_MS = 4000

// ── 表情面板 ──
const showEmojiPanel = ref(false)
const EMOJIS = [
  '😀','😁','😂','🤣','😊','😍','😘','😎','🤔','😴','😭','😡',
  '👍','👎','👏','🙏','💪','🤝','✅','❌','💡','🔥','✨','⭐',
  '❤️','💔','💯','🎉','🎊','🎁','🌹','🌈','☀️','🌙','⚡','🌟',
  '🥳','😅','😇','🤩','😋','🥰','😜','🤗','😏','🙄','😱','😨',
  '🤯','😬','🤤','🐂','🐉','🚀','📌','👀','🍀','💐','🌸','🍎',
  '🍊','🍋','🍉','🍇','🍓','🍒','🍑','🥝','🌶️','🍿','🍕','🍔',
  '🌭','🍟','🍜','🍣','🍱','🍰','🍩','🍪','🍫','🍬','🍭','🍮',
  '☕','🍵','🍺','🍻','🥂','🍷','🥃','🍸','🍹','🍾','🧊','💧',
]

// ── 搜索 ──
const showSearch = ref(false)
const searchKeyword = ref('')
const searchInputRef = ref<HTMLInputElement | null>(null)

const filteredMessages = computed(() => {
  const kw = searchKeyword.value.trim().toLowerCase()
  if (!kw) return messages.value
  return messages.value.filter(
    (m) =>
      !m.deleted &&
      (m.content.toLowerCase().includes(kw) || m.senderName.toLowerCase().includes(kw)),
  )
})

function toggleSearch() {
  showSearch.value = !showSearch.value
  if (showSearch.value) {
    nextTick(() => searchInputRef.value?.focus())
  } else {
    searchKeyword.value = ''
  }
}

// ── @ 提及 ──
const showMention = ref(false)
const mentionQuery = ref('')
const mentionIndex = ref(0)
const mentionStart = ref(0)
const textareaRef = ref<HTMLTextAreaElement | null>(null)

const mentionCandidates = computed(() => {
  const kw = mentionQuery.value.toLowerCase()
  return allMembers.value.filter((m) => m.displayName.toLowerCase().includes(kw))
})

function insertMention(name = '厘里') {
  const token = `@${name} `
  const cur = draft.value
  if (cur.includes(`@${name}`)) return
  draft.value = cur ? `${cur} ${token}` : token
  nextTick(() => focusTextarea())
}

function onInput() {
  const el = textareaRef.value
  if (!el) return
  const pos = el.selectionStart ?? 0
  const text = draft.value.slice(0, pos)
  const idx = text.lastIndexOf('@')
  if (idx >= 0) {
    const query = text.slice(idx + 1)
    if (!query.includes(' ')) {
      mentionQuery.value = query
      mentionStart.value = idx
      mentionIndex.value = 0
      showMention.value = true
      return
    }
  }
  showMention.value = false
}

function selectMention(member: GroupMemberItem) {
  const before = draft.value.slice(0, mentionStart.value)
  const after = draft.value.slice(mentionStart.value + mentionQuery.value.length + 1)
  draft.value = `${before}@${member.displayName} ${after}`
  showMention.value = false
  nextTick(() => {
    focusTextarea()
    const el = textareaRef.value
    if (!el) return
    const newPos = `${before}@${member.displayName} `.length
    el.setSelectionRange(newPos, newPos)
  })
}

function onMentionKeydown(e: KeyboardEvent) {
  if (!showMention.value) return
  const list = mentionCandidates.value
  if (list.length === 0) return
  if (e.key === 'ArrowDown') {
    e.preventDefault()
    mentionIndex.value = (mentionIndex.value + 1) % list.length
  } else if (e.key === 'ArrowUp') {
    e.preventDefault()
    mentionIndex.value = (mentionIndex.value - 1 + list.length) % list.length
  } else if (e.key === 'Enter' || e.key === 'Tab') {
    e.preventDefault()
    const target = list[mentionIndex.value]
    if (target) selectMention(target)
  } else if (e.key === 'Escape') {
    showMention.value = false
  }
}

// ── 右键菜单 ──
const contextMenu = ref<{
  visible: boolean
  x: number
  y: number
  msg: ChatMessage | null
}>({ visible: false, x: 0, y: 0, msg: null })

function showContextMenu(e: MouseEvent, msg: ChatMessage) {
  e.preventDefault()
  e.stopPropagation()
  contextMenu.value = {
    visible: true,
    x: e.clientX,
    y: e.clientY,
    msg,
  }
}

function hideContextMenu() {
  contextMenu.value.visible = false
}

function contextReply() {
  if (contextMenu.value.msg) startReply(contextMenu.value.msg)
  hideContextMenu()
}

function contextCopy() {
  const content = contextMenu.value.msg?.content
  if (content) {
    void navigator.clipboard.writeText(content).then(() => ElMessage.success('已复制'))
  }
  hideContextMenu()
}

function contextRecall() {
  if (contextMenu.value.msg) recall(contextMenu.value.msg)
  hideContextMenu()
}

// ── 群信息 ──
const showGroupInfo = ref(false)

// ── 生命周期 ──
onMounted(() => {
  void loadGroups()
  void chatUnreadStore.loadUnread()
  document.addEventListener('click', hideContextMenu)
})

onBeforeUnmount(() => {
  if (unsubscribe) unsubscribe()
  stopReadPoll()
  if (botTimer) clearTimeout(botTimer)
  if (readMarkTimer) clearTimeout(readMarkTimer)
  document.removeEventListener('click', hideContextMenu)
  // 离开聊天室时把当前正在查看的群组标记为已读，避免下次进来还显示未读
  void markGroupRead(selectedGroupId.value)
})

watch(
  () => appStore.currentGroupId,
  (id) => {
    if (id != null && id !== selectedGroupId.value) {
      void selectGroup(id)
    }
  },
)

// ── 群组加载与切换 ──
async function loadGroups() {
  try {
    const res = await fetchGroups()
    groups.value = [...res.ownedGroups, ...res.joinedGroups]
    const memberIds = new Set(groups.value.map((g) => g.groupId))
    let def = appStore.currentGroupId
    if (def == null || !memberIds.has(def)) {
      def = groups.value[0]?.groupId ?? null
    }
    if (def != null && def !== selectedGroupId.value) {
      await selectGroup(def)
    }
  } catch (e) {
    ElMessage.error((e as Error).message || '加载群组失败')
  }
}

async function selectGroup(groupId: number) {
  if (groupId === selectedGroupId.value) return
  if (unsubscribe) {
    unsubscribe()
    unsubscribe = null
  }
  const previousGroupId = selectedGroupId.value
  selectedGroupId.value = groupId
  appStore.setCurrentGroupId(groupId)
  messages.value = []
  unreadCount.value = 0
  hasMore.value = true
  atBottom.value = true
  botTyping.value = false
  searchKeyword.value = ''
  showSearch.value = false
  showEmojiPanel.value = false
  expandedReadMsgId.value = null
  readReported.clear()

  // 切换前先把旧群组标记为已读（避免旧群未读一直挂着）
  if (previousGroupId != null) {
    void markGroupRead(previousGroupId)
  }

  await Promise.all([loadMessages(), loadMembers()])
  unsubscribe = subscribeChat(groupId, onSseMessage, onReadEvent)
  startReadPoll()

  // 打开群组即视为已读：立即把该群未读徽章清掉（不再依赖"滚到底"才清，
  // 否则短会话/不滚动时徽章永远不消失，必须刷新页面才变化）
  void markGroupRead(groupId)
}

async function loadMembers() {
  if (selectedGroupId.value == null) return
  try {
    members.value = await fetchGroupMembers(selectedGroupId.value)
  } catch (e) {
    console.warn('加载成员失败:', e)
    members.value = []
  }
}

// ── 消息加载 ──
async function loadMessages() {
  if (selectedGroupId.value == null) return
  loading.value = true
  try {
    const msgs = await fetchChatMessages(selectedGroupId.value)
    messages.value = msgs
    hasMore.value = msgs.length >= 50
    atBottom.value = true
    await nextTick()
    scrollToBottom()
    // 标记"刚加载完"，接下来的程序化滚动不会立即触发已读
    justLoaded = true
    setTimeout(() => {
      justLoaded = false
    }, 400)
    await reportReadForVisible()
  } catch (e) {
    ElMessage.error((e as Error).message || '加载聊天记录失败')
  } finally {
    loading.value = false
  }
}

async function loadEarlier() {
  if (selectedGroupId.value == null || loadingMore.value || !hasMore.value) return
  if (messages.value.length === 0) return
  const first = messages.value[0]
  if (!first) return
  const firstId = first.id
  loadingMore.value = true
  const prevHeight = scroller.value?.scrollHeight ?? 0
  try {
    const earlier = await fetchChatMessages(selectedGroupId.value, firstId)
    if (earlier.length < 50) hasMore.value = false
    const existing = new Set(messages.value.map((m) => m.id))
    const toAdd = earlier.filter((m) => !existing.has(m.id))
    messages.value = [...toAdd, ...messages.value]
    await nextTick()
    if (scroller.value) {
      const newHeight = scroller.value.scrollHeight
      scroller.value.scrollTop = Math.max(0, newHeight - prevHeight)
    }
  } catch (e) {
    ElMessage.error((e as Error).message || '加载更早消息失败')
  } finally {
    loadingMore.value = false
  }
}

/** 收到 SSE 消息：去重 / 更新后追加 */
function appendMessage(msg: ChatMessage) {
  const idx = messages.value.findIndex((m) => m.id === msg.id)
  if (idx >= 0) {
    messages.value[idx] = msg
    return
  }
  messages.value.push(msg)
  if (atBottom.value) {
    nextTick(scrollToBottom)
  } else {
    unreadCount.value += 1
  }
}

function onSseMessage(msg: ChatMessage) {
  const isCurrentGroup = msg.groupId === selectedGroupId.value
  appendMessage(msg)
  if (msg.isBot) setBotTyping(false)
  if (isCurrentGroup) {
    // 正在查看该群且已在底部：视为已读，清掉全局未读
    if (atBottom.value) {
      scheduleMarkGroupRead(msg.groupId)
    }
    // 不在底部时交给页面内的"N 条新消息"提示处理，不动全局徽章
  } else {
    // 其它群的新消息：本地累加未读（轮询也会同步，这里让反馈更即时）
    chatUnreadStore.increment(msg.groupId)
  }
  // 新出现的他人消息，延时批量上报已读
  if (!isOwnMsg(msg) && !msg.deleted) {
    void reportReadForVisible()
  }
}

function onReadEvent(e: ChatReadEvent) {
  const msg = messages.value.find((m) => m.id === e.messageId)
  if (msg) msg.readCount = e.readCount
}

/** 将当前可见的他人消息批量上报已读（去重，失败可重试） */
async function reportReadForVisible() {
  if (selectedGroupId.value == null) return
  const pending: number[] = []
  for (const m of messages.value) {
    if (isOwnMsg(m) || m.deleted) continue
    if (readReported.has(m.id)) continue
    readReported.add(m.id)
    pending.push(m.id)
  }
  for (const id of pending) {
    try {
      await markMessageRead(selectedGroupId.value, id)
    } catch {
      readReported.delete(id) // 失败留待下次重试
    }
  }
}

/**
 * 定时校准当前群组内消息的已读人数：用已有的消息列表接口拉取最新 readCount 并合并进界面，
 * 作为 SSE read 事件漏推（如发送方未打开该群、SSE 短暂断线重连）时的兜底，
 * 保证「X人已读」无需手动刷新页面即可更新。只更新 readCount 字段，不改变消息顺序/其它状态。
 */
async function reconcileReadCounts() {
  if (selectedGroupId.value == null || messages.value.length === 0) return
  try {
    const latest = await fetchChatMessages(selectedGroupId.value)
    const countMap = new Map<number, number>()
    for (const m of latest) {
      if (typeof m.readCount === 'number') countMap.set(m.id, m.readCount)
    }
    for (const m of messages.value) {
      const c = countMap.get(m.id)
      if (c !== undefined && c !== (m.readCount ?? 0)) {
        m.readCount = c
      }
    }
  } catch {
    // 单次失败忽略，下个周期重试
  }
}

function startReadPoll() {
  stopReadPoll()
  readPollTimer = setInterval(() => void reconcileReadCounts(), READ_POLL_INTERVAL_MS)
}

function stopReadPoll() {
  if (readPollTimer != null) {
    clearInterval(readPollTimer)
    readPollTimer = null
  }
}

async function toggleReadMembers(msg: ChatMessage) {
  if (expandedReadMsgId.value === msg.id) {
    expandedReadMsgId.value = null
    return
  }
  expandedReadMsgId.value = msg.id
  if (!readMembersMap[msg.id] && selectedGroupId.value != null) {
    try {
      readMembersMap[msg.id] = await fetchReadMembers(selectedGroupId.value, msg.id)
    } catch {
      readMembersMap[msg.id] = []
    }
  }
}

// ── 发送 / 引用 / 撤回 ──
const draft = ref('')

// ── 待发送媒体（本地预览 + 待上传文件）──
const { pendingMedia, addFiles, removeMedia, clearMedia } = useChatMediaPicker()
const mediaInputRef = ref<HTMLInputElement | null>(null)

function onPickImage() {
  if (sending.value || selectedGroupId.value == null) return
  mediaInputRef.value?.click()
}

function onImageChange(e: Event) {
  const input = e.target as HTMLInputElement
  addFiles(Array.from(input.files ?? []))
  // 重置，确保同名文件可再次选择
  input.value = ''
}

async function sendMessage() {
  const content = draft.value.trim()
  if (!content || selectedGroupId.value == null || sending.value) return
  sending.value = true
  const quotedId = replyTarget.value?.id ?? null
  const mentionBot = content.includes('@厘里')
  try {
    // 先上传媒体，得到可随消息提交的代理 URL 与类型
    const media: PendingMedia[] = pendingMedia.value.map((p) => ({ ...p }))
    const uploaded: Array<{ kind: PendingMedia['kind']; url: string }> = []
    if (media.length > 0) {
      for (const p of media) {
        const result = await uploadChatMedia(p.file)
        uploaded.push({ kind: result.kind, url: result.url })
      }
    }
    const msg = await sendChatMessage(selectedGroupId.value, content, quotedId, undefined, uploaded)
    atBottom.value = true
    appendMessage(msg)
    draft.value = ''
    clearMedia()
    replyTarget.value = null
    showMention.value = false
    showEmojiPanel.value = false
    if (mentionBot) setBotTyping(true)
  } catch (e) {
    ElMessage.error((e as Error).message || '发送失败')
  } finally {
    sending.value = false
  }
}

function startReply(msg: ChatMessage) {
  replyTarget.value = msg
  nextTick(() => focusTextarea())
}

function cancelReply() {
  replyTarget.value = null
}

async function recall(msg: ChatMessage) {
  if (selectedGroupId.value == null) return
  try {
    await recallChatMessage(selectedGroupId.value, msg.id)
    const idx = messages.value.findIndex((m) => m.id === msg.id)
    const existing = messages.value[idx]
    if (idx >= 0 && existing) {
      messages.value[idx] = { ...existing, deleted: true }
    }
    ElMessage.success('已撤回')
  } catch (e) {
    ElMessage.error((e as Error).message || '撤回失败')
  }
}

function setBotTyping(v: boolean) {
  botTyping.value = v
  if (botTimer) {
    clearTimeout(botTimer)
    botTimer = null
  }
  if (v) {
    botTimer = setTimeout(() => {
      botTyping.value = false
      botTimer = null
    }, 30000)
  }
}

// ── 表情面板 ──
function insertEmoji(emoji: string) {
  draft.value += emoji
  nextTick(() => focusTextarea())
}

// ── 滚动与自动贴底 ──
function scrollToBottom() {
  const sc = scroller.value
  if (!sc) return
  sc.scrollTop = sc.scrollHeight
}

function onScroll() {
  const sc = scroller.value
  if (!sc) return
  atBottom.value = sc.scrollHeight - sc.scrollTop - sc.clientHeight < 60
  if (atBottom.value && unreadCount.value > 0) {
    unreadCount.value = 0
  }
  // 用户滚到底部视为已读（刚加载完的瞬间除外，避免程序化滚动误判）
  if (atBottom.value && !justLoaded && selectedGroupId.value != null) {
    scheduleMarkGroupRead(selectedGroupId.value)
  }
  if (sc.scrollTop < 12) {
    void loadEarlier()
  }
}

function jumpToBottom() {
  unreadCount.value = 0
  atBottom.value = true
  nextTick(scrollToBottom)
}

// ── 渲染辅助 ──
const BOT_NAME = '厘里'

/** 将消息内容渲染为安全的 Markdown HTML（统一走防 XSS 渲染器） */
function renderMarkdown(content: string): string {
  return renderMarkdownSafe(content)
}

function avatarText(name: string): string {
  return (name || '?').trim().charAt(0).toUpperCase() || '?'
}

function avatarGradient(name: string): string {
  let hash = 0
  for (let i = 0; i < name.length; i++) hash = name.charCodeAt(i) + ((hash << 5) - hash)
  const h = Math.abs(hash % 360)
  return `linear-gradient(135deg, hsl(${h} 70% 55%), hsl(${(h + 40) % 360} 75% 60%))`
}

/**
 * 判断消息是否为「当前登录用户」发出。
 *
 * 关键：不能信任后端在 SSE 广播中下发的 isOwn。后端发送消息时，广播出去的
 * ChatMessageVO 是以「发送者」视角计算的 isOwn，所有订阅者收到的是同一份对象，
 * 导致其它账号也会把自己的消息错误地显示在右侧（刷新后重新拉取 HTTP 列表才恢复正确）。
 * 因此这里始终以本机登录用户的 userId 与发送者比对，保证多账号同机登录时左右对齐正确。
 */
function isOwnMsg(msg: ChatMessage): boolean {
  if (msg.isBot) return false
  const cur = authStore.currentUser?.userId
  return msg.senderUserId != null && cur != null && msg.senderUserId === cur
}

/** 是否可撤回：本人发送，或当前用户为该群群主。 */
function canDeleteMsg(msg: ChatMessage): boolean {
  if (msg.isBot) return false
  return isOwnMsg(msg) || isOwner.value
}

function bubbleClass(msg: ChatMessage): string {
  if (msg.isBot) return 'msg--bot'
  if (isOwnMsg(msg)) return 'msg--own'
  return 'msg--other'
}

/** 整条消息是否仅由 emoji 组成（用于大表情展示） */
function isPureEmoji(text: string): boolean {
  const t = (text || '').trim()
  if (!t) return false
  const stripped = t.replace(/[\u200d\s️‍]/g, '')
  if (stripped.length === 0 || stripped.length > 6) return false
  return /^[\p{Extended_Pictographic}\uFE0F]+$/u.test(stripped)
}

/** 将正文按 @提及 拆分为片段，用于高亮渲染 */
function renderContent(content: string): { text: string; mention: boolean }[] {
  const names = allMembers.value.map((m) => m.displayName).filter(Boolean)
  if (names.length === 0) return [{ text: content, mention: false }]
  const escaped = names.map((n) => n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
  const re = new RegExp(`@(${escaped.join('|')})`, 'g')
  const parts: { text: string; mention: boolean }[] = []
  let last = 0
  let m: RegExpExecArray | null
  while ((m = re.exec(content)) !== null) {
    if (m.index > last) parts.push({ text: content.slice(last, m.index), mention: false })
    parts.push({ text: m[0], mention: true })
    last = m.index + m[0].length
  }
  if (last < content.length) parts.push({ text: content.slice(last), mention: false })
  return parts
}

function isSameDay(a: Date, b: Date): boolean {
  return (
    a.getFullYear() === b.getFullYear() &&
    a.getMonth() === b.getMonth() &&
    a.getDate() === b.getDate()
  )
}

function showTimeSeparator(i: number, list: ChatMessage[]): boolean {
  if (i === 0) return true
  const prev = list[i - 1]
  const cur = list[i]
  if (!prev || !cur) return false
  const pt = new Date(prev.createdAt).getTime()
  const ct = new Date(cur.createdAt).getTime()
  if (Number.isNaN(pt) || Number.isNaN(ct)) return false
  if (ct - pt > 5 * 60 * 1000) return true
  return !isSameDay(new Date(pt), new Date(ct))
}

function formatSeparator(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  const pad = (n: number) => String(n).padStart(2, '0')
  const time = `${pad(d.getHours())}:${pad(d.getMinutes())}`
  const now = new Date()
  if (isSameDay(d, now)) return `今天 ${time}`
  const yest = new Date(now)
  yest.setDate(now.getDate() - 1)
  if (isSameDay(d, yest)) return `昨天 ${time}`
  if (d.getFullYear() === now.getFullYear())
    return `${d.getMonth() + 1}月${d.getDate()}日 ${time}`
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${time}`
}

function formatTime(iso: string): string {
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

function onInputKeydown(e: KeyboardEvent) {
  if (showMention.value) {
    onMentionKeydown(e)
    return
  }
  if (e.key === 'Enter' && !e.shiftKey) {
    e.preventDefault()
    if (!sending.value && draft.value.trim()) void sendMessage()
  }
}

function focusTextarea() {
  textareaRef.value?.focus()
}

function roleLabel(role: string): string {
  if (role === 'OWNER') return '群主'
  if (role === 'ADMIN') return '管理员'
  if (role === 'BOT') return 'AI'
  return ''
}

function memberAvatarClass(role: string): string {
  if (role === 'OWNER') return 'member__avatar--owner'
  if (role === 'BOT') return 'member__avatar--bot'
  return ''
}

// ── 头像与个人资料卡辅助 ──
interface AvatarInfo {
  /** 头像 URL，为空时降级到首字母 */
  url: string | undefined
  /** 首字母兜底文本 */
  text: string
  /** 是否为机器人 */
  isBot: boolean
}

const BOT_GRADIENT = 'linear-gradient(135deg, #6d5efc, #9b6cff)'

/** 成员映射表：userId -> 成员（含机器人），用于按发送者解析最新头像/昵称 */
const memberMap = computed(() => {
  const map = new Map<number, GroupMemberItem>()
  for (const m of allMembers.value) map.set(m.userId, m)
  return map
})

function buildAvatar(member: GroupMemberItem | null, isBot: boolean): AvatarInfo {
  if (isBot) return { url: undefined, text: 'AI', isBot: true }
  if (!member) return { url: undefined, text: '?', isBot: false }
  return { url: member.avatar ?? undefined, text: avatarText(member.displayName), isBot: false }
}

function msgAvatar(msg: ChatMessage): AvatarInfo {
  if (msg.isBot) return buildAvatar(null, true)
  const m = msg.senderUserId != null ? (memberMap.value.get(msg.senderUserId) ?? null) : null
  return buildAvatar(m, false)
}

function memberAvatar(m: GroupMemberItem): AvatarInfo {
  return buildAvatar(m, m.role === 'BOT')
}

function avatarStyle(info: AvatarInfo): Record<string, string> {
  if (info.url) return { background: 'transparent' }
  return { background: info.isBot ? BOT_GRADIENT : avatarGradient(info.text) }
}

function displayNameOf(msg: ChatMessage): string {
  if (msg.isBot) return BOT_NAME
  const m = msg.senderUserId != null ? (memberMap.value.get(msg.senderUserId) ?? null) : null
  return m?.displayName ?? msg.senderName ?? '?'
}

const profileVisible = ref(false)
const profileMember = ref<GroupMemberItem | null>(null)

function openProfile(member: GroupMemberItem) {
  profileMember.value = member
  profileVisible.value = true
}

function closeProfile() {
  profileVisible.value = false
}

function openProfileByMessage(msg: ChatMessage) {
  if (msg.isBot || msg.senderUserId == null) {
    openProfile(botMember)
    return
  }
  const m = memberMap.value.get(msg.senderUserId)
  if (m) openProfile(m)
}

function profileRoleLabel(role?: string): string {
  if (role === 'OWNER') return '群主'
  if (role === 'ADMIN') return '管理员'
  if (role === 'BOT') return 'AI 助手'
  return '成员'
}

function profileInitials(): string {
  const m = profileMember.value
  if (!m) return '?'
  if (m.role === 'BOT') return 'AI'
  return avatarText(m.displayName)
}

function profileAvatarStyle(): Record<string, string> {
  const m = profileMember.value
  if (!m) return { background: BOT_GRADIENT }
  if (m.avatar) return { background: 'transparent' }
  return { background: m.role === 'BOT' ? BOT_GRADIENT : avatarGradient(m.displayName) }
}
</script>

<template>
  <div class="chat-layout">
    <!-- 左侧：群组列表 -->
    <aside class="chat-sidebar chat-sidebar--left">
      <div class="sidebar-search">
        <input v-model="groupSearch" type="text" placeholder="搜索群组" />
      </div>
      <div class="group-list">
        <div
          v-for="g in filteredGroups"
          :key="g.groupId"
          class="group-item"
          :class="{ 'group-item--active': g.groupId === selectedGroupId }"
          @click="selectGroup(g.groupId)"
        >
          <div class="group-avatar">{{ avatarText(g.groupName) }}</div>
          <div class="group-info">
            <div class="group-name">{{ g.groupName }}</div>
            <div class="group-meta">{{ g.role === 'OWNER' ? '我创建的' : '已加入' }}</div>
          </div>
          <span
            v-if="chatUnreadStore.unreadByGroup(g.groupId) > 0"
            class="group-item__badge"
          >
            {{ chatUnreadStore.unreadByGroup(g.groupId) > 99 ? '99+' : chatUnreadStore.unreadByGroup(g.groupId) }}
          </span>
        </div>
        <div v-if="filteredGroups.length === 0" class="sidebar-empty">暂无匹配群组</div>
      </div>
    </aside>

    <!-- 中间：聊天主区域 -->
    <main class="chat-main">
      <template v-if="selectedGroupId == null">
        <div class="chat-empty">
          <el-empty description="你还没有加入任何群组" />
        </div>
      </template>

      <template v-else>
        <!-- 顶部标题栏 -->
        <header class="chat-header">
          <div class="chat-header__info">
            <h2 class="chat-header__title">{{ selectedGroup?.groupName }}</h2>
            <span class="chat-header__count">（{{ allMembers.length }}人）</span>
          </div>
          <div class="chat-header__actions">
            <button
              class="header-btn"
              :class="{ 'header-btn--active': showSearch }"
              title="搜索消息"
              @click="toggleSearch"
            >
              <svg viewBox="0 0 24 24" width="18" height="18">
                <path
                  fill="currentColor"
                  d="M15.5 14h-.79l-.28-.27A6.471 6.471 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zM9.5 14C7.57 14 6 12.43 6 10.5S7.57 7 9.5 7 13 8.57 13 10.5 11.43 14 9.5 14z"
                />
              </svg>
            </button>
            <button
              class="header-btn"
              :class="{ 'header-btn--active': showMemberSidebar }"
              title="群成员"
              @click="showMemberSidebar = !showMemberSidebar"
            >
              <svg viewBox="0 0 24 24" width="18" height="18">
                <path
                  fill="currentColor"
                  d="M16 11c1.66 0 2.99-1.34 2.99-3S17.66 5 16 5s-3 1.34-3 3 1.34 3 3 3zm-8 0c1.66 0 2.99-1.34 2.99-3S9.66 5 8 5 5 6.34 5 8s1.34 3 3 3zm0 2c-2.33 0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-3.5-7-3.5zm8 0c-.29 0-.62.02-.97.05 1.16.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z"
                />
              </svg>
            </button>
            <button class="header-btn" title="群信息" @click="showGroupInfo = true">
              <svg viewBox="0 0 24 24" width="18" height="18">
                <path
                  fill="currentColor"
                  d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z"
                />
              </svg>
            </button>
          </div>
        </header>

        <!-- 搜索条 -->
        <div v-if="showSearch" class="search-bar">
          <input
            ref="searchInputRef"
            v-model="searchKeyword"
            type="text"
            placeholder="搜索当前群聊消息"
          />
          <button class="search-close" @click="toggleSearch">×</button>
        </div>

        <!-- 消息区 -->
        <div ref="scroller" class="chat-scroll" @scroll="onScroll">
          <div v-if="loading" class="chat-status">加载中…</div>

          <div
            v-for="(msg, i) in filteredMessages"
            :key="msg.id"
            class="msg-wrap"
            :class="[bubbleClass(msg), { 'msg-wrap--big': isPureEmoji(msg.content) && !msg.deleted }]"
            @contextmenu="showContextMenu($event, msg)"
          >
            <div v-if="showTimeSeparator(i, filteredMessages)" class="time-sep">
              {{ formatSeparator(msg.createdAt) }}
            </div>

            <div class="msg" :class="bubbleClass(msg)">
              <div
                class="msg__avatar"
                :style="avatarStyle(msgAvatar(msg))"
                @click="openProfileByMessage(msg)"
              >
                <img v-if="msgAvatar(msg).url" :src="msgAvatar(msg).url" class="avatar-img" alt="" />
                <span v-else>{{ msgAvatar(msg).text }}</span>
              </div>

              <div class="msg__main">
                <div v-if="!isOwnMsg(msg)" class="msg__name-row">
                  <span class="msg__name" @click="openProfileByMessage(msg)">{{ displayNameOf(msg) }}</span>
                  <span class="msg__time">{{ formatTime(msg.createdAt) }}</span>
                </div>

                <div class="msg__bubble" :class="{ 'msg__bubble--big': isPureEmoji(msg.content) && !msg.deleted }">
                  <div v-if="msg.quotedMessageId && msg.quotedContent" class="msg__quote">
                    <div class="msg__quote-line" />
                    <div class="msg__quote-body">
                      <div class="msg__quote-name">{{ msg.quotedSenderName }}</div>
                      <div class="msg__quote-text">{{ msg.quotedContent }}</div>
                    </div>
                  </div>

                  <div v-if="msg.deleted" class="msg__deleted">
                    <svg viewBox="0 0 24 24" width="12" height="12">
                      <path
                        fill="currentColor"
                        d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-2 15l-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-9 9z"
                      />
                    </svg>
                    消息已撤回
                  </div>
                  <div
                    v-else-if="msg.isBot"
                    class="msg__text msg__md"
                    v-html="renderMarkdown(msg.content)"
                  />
                  <div v-else class="msg__text" :class="{ 'msg__text--big': isPureEmoji(msg.content) }">
                    <span
                      v-for="(p, idx) in renderContent(msg.content)"
                      :key="idx"
                      :class="{ 'mention-inline': p.mention }"
                      >{{ p.text }}</span
                    >
                  </div>
                  <div v-if="msg.media && msg.media.length" class="msg__images">
                    <template v-for="(m, idx) in msg.media" :key="idx">
                      <img v-if="m.kind === 'image'" :src="m.url" class="msg__image" alt="消息图片" loading="lazy" />
                      <video v-else-if="m.kind === 'video'" :src="m.url" class="msg__image" controls muted playsinline />
                      <a v-else :href="m.url" target="_blank" rel="noopener" class="msg__file">
                        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                          <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                          <polyline points="14 2 14 8 20 8" />
                        </svg>
                        <span>{{ mediaFileName(m.url) }}</span>
                      </a>
                    </template>
                  </div>
                  <div v-else-if="msg.imageUrls && msg.imageUrls.length" class="msg__images">
                    <img v-for="(src, idx) in msg.imageUrls" :key="idx" :src="src" class="msg__image" alt="消息图片" loading="lazy" />
                  </div>
                </div>

                <div v-if="isOwnMsg(msg) && !msg.deleted" class="msg__state">
                  已发送
                  <span
                    v-if="(msg.readCount ?? 0) > 0"
                    class="msg__read"
                    @click="toggleReadMembers(msg)"
                  >
                    · {{ msg.readCount }} 人已读
                    <div v-if="expandedReadMsgId === msg.id" class="msg__read-pop">
                      <div
                        v-for="name in readMembersMap[msg.id]"
                        :key="name"
                        class="msg__read-item"
                      >
                        {{ name }}
                      </div>
                      <div v-if="(readMembersMap[msg.id] || []).length === 0" class="msg__read-empty">
                        暂无
                      </div>
                    </div>
                  </span>
                </div>
              </div>
            </div>
          </div>

          <div v-if="!loading && filteredMessages.length === 0" class="chat-status chat-status--muted">
            {{ searchKeyword ? '没有找到匹配的消息' : '还没有消息，来打个招呼吧～' }}
          </div>

          <div v-if="botTyping" class="bot-typing">
            <div class="bot-typing__avatar">AI</div>
            <div class="bot-typing__bubble">
              <span class="bot-typing__dot" />
              <span class="bot-typing__dot" />
              <span class="bot-typing__dot" />
            </div>
          </div>

          <!-- 新消息提示药丸 -->
          <transition name="pill">
            <button v-if="unreadCount > 0" class="new-pill" @click="jumpToBottom">
              {{ unreadCount }} 条新消息 ↓
            </button>
          </transition>
        </div>

        <!-- 底部输入区 -->
        <footer class="composer">
          <div v-if="replyTarget" class="composer__reply">
            <div class="composer__reply-text">
              回复 {{ replyTarget.isBot ? BOT_NAME : replyTarget.senderName }}
              <span v-if="replyTarget.content && !replyTarget.deleted" class="composer__reply-preview">
                ：{{ replyTarget.content }}
              </span>
            </div>
            <button class="composer__reply-close" @click="cancelReply">×</button>
          </div>

          <!-- 表情面板 -->
          <div v-if="showEmojiPanel" class="emoji-panel" @click.stop>
            <div
              v-for="e in EMOJIS"
              :key="e"
              class="emoji-item"
              @click="insertEmoji(e)"
            >
              {{ e }}
            </div>
          </div>

        <!-- 待发送媒体预览 -->
        <div v-if="pendingMedia.length" class="composer__previews">
          <div v-for="m in pendingMedia" :key="m.id" class="composer__preview" :class="`composer__preview--${m.kind}`">
            <img v-if="m.kind === 'image'" :src="m.preview" alt="待发送图片" />
            <video v-else-if="m.kind === 'video'" :src="m.preview" muted playsinline />
            <div v-else class="composer__preview-file">
              <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                <polyline points="14 2 14 8 20 8" />
              </svg>
              <span class="composer__preview-file-name">{{ m.name }}</span>
            </div>
            <button class="composer__preview-remove" type="button" title="移除" @click="removeMedia(m.id)">
                ×
              </button>
            </div>
          </div>

          <input
            ref="mediaInputRef"
            type="file"
            accept="image/*,video/*,.pdf,.txt,.md,.csv,.json,.xls,.xlsx,.doc,.docx,.ppt,.pptx,.zip,.rar,.7z"
            multiple
            class="composer__file-input"
            @change="onImageChange"
          />

          <div class="composer__row">
            <div class="composer__input-wrap">
              <textarea
                ref="textareaRef"
                v-model="draft"
                class="composer__input"
                rows="3"
                placeholder="输入消息，@厘里 可呼叫 AI 助手"
                @input="onInput"
                @keydown="onInputKeydown"
              />

              <!-- 快捷入口（融入输入框左下角，不再单独占一行） -->
              <div class="composer__quick-actions">
                <button
                  class="composer__quick-btn"
                  title="上传文件/附件（自动切换视觉模型理解）"
                  @click="onPickImage"
                >
                  <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                    <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                    <polyline points="14 2 14 8 20 8" />
                    <line x1="12" y1="15" x2="12" y2="3" />
                    <polyline points="8 7 12 3 16 7" />
                  </svg>
                </button>
                <button
                  class="composer__quick-btn"
                  :class="{ 'composer__quick-btn--active': showEmojiPanel }"
                  title="表情"
                  @click="showEmojiPanel = !showEmojiPanel"
                >
                  😊
                </button>
                <button class="composer__quick-btn" title="@ 成员" @click="insertMention()">@</button>
              </div>

              <!-- @ 提及下拉 -->
              <div v-if="showMention && mentionCandidates.length" class="mention-panel">
                <div
                  v-for="(m, idx) in mentionCandidates"
                  :key="m.userId"
                  class="mention-item"
                  :class="{ 'mention-item--active': idx === mentionIndex }"
                  @mousedown.prevent="selectMention(m)"
                >
                  <div
                    class="mention-avatar"
                    :style="avatarStyle(memberAvatar(m))"
                  >
                    <img v-if="memberAvatar(m).url" :src="memberAvatar(m).url" class="avatar-img" alt="" />
                    <span v-else>{{ memberAvatar(m).text }}</span>
                  </div>
                  <span class="mention-name">{{ m.displayName }}</span>
                  <span v-if="roleLabel(m.role)" class="mention-role">{{ roleLabel(m.role) }}</span>
                </div>
              </div>
            </div>

            <el-button
              type="primary"
              class="send-btn"
              :loading="sending"
              :disabled="!draft.trim()"
              @click="sendMessage"
            >
              发送
            </el-button>
          </div>
          <div class="composer__hint">
            <kbd>Enter</kbd> 发送 · <kbd>Shift + Enter</kbd> 换行 · <code>@成员</code> 或 <code>@厘里</code>
          </div>
        </footer>
      </template>
    </main>

    <!-- 右侧：群成员 -->
    <aside v-if="selectedGroupId != null && showMemberSidebar" class="chat-sidebar chat-sidebar--right">
      <div class="sidebar-header">
        <span class="sidebar-title">群成员</span>
        <span class="sidebar-count">{{ allMembers.length }}</span>
      </div>
      <div class="sidebar-search">
        <input v-model="memberSearch" type="text" placeholder="搜索成员" />
      </div>
      <div class="member-list">
        <div
          v-for="m in filteredMembers"
          :key="m.userId"
          class="member-item"
          :class="{
            'member-item--me': m.userId === authStore.currentUser?.userId,
            'member-item--owner': m.role === 'OWNER',
          }"
          @click="openProfile(m)"
        >
          <div
            class="member__avatar"
            :class="memberAvatarClass(m.role)"
            :style="avatarStyle(memberAvatar(m))"
          >
            <img v-if="memberAvatar(m).url" :src="memberAvatar(m).url" class="avatar-img" alt="" />
            <span v-else>{{ memberAvatar(m).text }}</span>
          </div>
          <div class="member__info">
            <div class="member__name">
              {{ m.displayName }}
              <span v-if="m.userId === authStore.currentUser?.userId" class="member__tag">我</span>
            </div>
            <div v-if="roleLabel(m.role)" class="member__role">{{ roleLabel(m.role) }}</div>
          </div>
        </div>
      </div>
      <div class="sidebar-footer">点击成员可快速 @</div>
    </aside>

    <!-- 群信息弹窗 -->
    <el-dialog
      v-model="showGroupInfo"
      title="群聊信息"
      width="420px"
      :append-to-body="false"
      align-center
    >
      <div class="group-info">
        <div class="group-info__row">
          <span class="group-info__label">群名称</span>
          <span class="group-info__value">{{ selectedGroup?.groupName }}</span>
        </div>
        <div class="group-info__row">
          <span class="group-info__label">群号</span>
          <span class="group-info__value">{{ selectedGroup?.groupCode }}</span>
        </div>
        <div class="group-info__row">
          <span class="group-info__label">成员数</span>
          <span class="group-info__value">{{ allMembers.length }} 人</span>
        </div>
        <div class="group-info__row">
          <span class="group-info__label">群主</span>
          <span class="group-info__value">{{ owner?.displayName ?? '-' }}</span>
        </div>
        <div class="group-info__row">
          <span class="group-info__label">AI 助手</span>
          <span class="group-info__value">厘里（@厘里 即可呼叫）</span>
        </div>
      </div>
      <template #footer>
        <el-button @click="showGroupInfo = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 右键菜单 -->
    <div
      v-if="contextMenu.visible"
      class="context-menu"
      :style="{ left: `${contextMenu.x}px`, top: `${contextMenu.y}px` }"
      @click.stop
    >
      <div class="context-item" @click="contextReply">引用</div>
      <div class="context-item" @click="contextCopy">复制</div>
      <div
        v-if="contextMenu.msg && canDeleteMsg(contextMenu.msg)"
        class="context-item context-item--danger"
        @click="contextRecall"
      >
        撤回
      </div>
    </div>

    <!-- 个人资料卡 -->
    <el-dialog
      v-model="profileVisible"
      title="个人资料"
      width="360px"
      :append-to-body="false"
      align-center
    >
      <div v-if="profileMember" class="profile-card">
        <div class="profile-card__avatar" :style="profileAvatarStyle()">
          <img v-if="profileMember.avatar" :src="profileMember.avatar" class="avatar-img avatar-img--lg" alt="" />
          <span v-else>{{ profileInitials() }}</span>
        </div>
        <div class="profile-card__name">
          {{ profileMember.displayName }}
          <span v-if="profileMember.userId === authStore.currentUser?.userId" class="member__tag">我</span>
        </div>
        <div class="profile-card__role">{{ profileRoleLabel(profileMember.role) }}</div>
        <div class="profile-card__row">
          <span class="profile-card__label">账号</span>
          <span class="profile-card__value">{{ profileMember.userCode }}</span>
        </div>
        <div class="profile-card__bio">
          {{ profileMember.bio && profileMember.bio.trim() ? profileMember.bio : '这个人还没有填写简介' }}
        </div>
      </div>
      <template #footer>
        <el-button
          v-if="profileMember && profileMember.userId !== authStore.currentUser?.userId && profileMember.role !== 'BOT'"
          @click="insertMention(profileMember.displayName)"
        >
          @TA
        </el-button>
        <el-button @click="closeProfile">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
/* ── Layout ── */
.chat-layout {
  display: flex;
  position: absolute;
  inset: 0;
  background: #f0f2f5;
  overflow: hidden;
}

/* ── Sidebars common ── */
.chat-sidebar {
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  background: #fafafa;
  border-right: 1px solid var(--border-default, #e8e8e8);
}

.chat-sidebar--left {
  width: 220px;
}

.chat-sidebar--right {
  width: 232px;
  border-right: none;
  border-left: 1px solid var(--border-default, #e8e8e8);
}

.sidebar-header {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 16px;
  border-bottom: 1px solid var(--border-default, #e8e8e8);
}

.sidebar-title {
  font-size: 0.95rem;
  font-weight: 600;
  color: var(--text-primary, #1f2937);
}

.sidebar-count {
  font-size: 0.75rem;
  color: var(--text-muted, #9ca3af);
  background: #e5e7eb;
  padding: 1px 7px;
  border-radius: 10px;
}

.sidebar-search {
  flex-shrink: 0;
  padding: 10px 12px;
  border-bottom: 1px solid var(--border-default, #f3f4f6);
}

.sidebar-search input {
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 8px;
  font-size: 0.82rem;
  background: #fff;
  outline: none;
  transition: border-color 0.15s;
}

.sidebar-search input:focus {
  border-color: var(--brand-primary, #4a90d9);
}

.sidebar-empty {
  padding: 24px 12px;
  text-align: center;
  font-size: 0.8rem;
  color: var(--text-muted, #9ca3af);
}

/* ── Group list ── */
.group-list {
  flex: 1;
  overflow-y: auto;
  padding: 6px;
}

.group-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 8px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.15s;
}

.group-item:hover {
  background: #ededed;
}

.group-item--active {
  background: #e3eefe;
}

.group-avatar {
  flex-shrink: 0;
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: linear-gradient(135deg, #4a90d9, #5cc9c1);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 0.9rem;
}

.group-info {
  min-width: 0;
}

.group-name {
  font-size: 0.86rem;
  font-weight: 600;
  color: var(--text-primary, #1f2937);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.group-meta {
  font-size: 0.74rem;
  color: var(--text-muted, #9ca3af);
  margin-top: 2px;
}

.group-item__badge {
  flex-shrink: 0;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 9px;
  background: #f43f5e;
  color: #fff;
  font-size: 0.65rem;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
  margin-left: auto;
}

/* ── Main chat area ── */
.chat-main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  background: #f0f2f5;
}

.chat-empty {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
}

/* ── Header ── */
.chat-header {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 20px;
  background: #f7f8fa;
  border-bottom: 1px solid var(--border-default, #e8e8e8);
}

.chat-header__info {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.chat-header__title {
  font-size: 1.05rem;
  font-weight: 600;
  color: var(--text-primary, #1f2937);
  margin: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-header__count {
  font-size: 0.8rem;
  color: var(--text-muted, #9ca3af);
}

.chat-header__actions {
  display: flex;
  align-items: center;
  gap: 6px;
}

.header-btn {
  width: 34px;
  height: 34px;
  border: none;
  background: transparent;
  color: var(--text-secondary, #6b7280);
  border-radius: 8px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all 0.15s;
}

.header-btn:hover,
.header-btn--active {
  background: #e5e7eb;
  color: var(--text-primary, #1f2937);
}

/* ── Search bar ── */
.search-bar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 16px;
  background: #fff;
  border-bottom: 1px solid var(--border-default, #e8e8e8);
}

.search-bar input {
  flex: 1;
  height: 32px;
  padding: 0 12px;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 8px;
  font-size: 0.85rem;
  outline: none;
}

.search-bar input:focus {
  border-color: var(--brand-primary, #4a90d9);
}

.search-close {
  width: 28px;
  height: 28px;
  border: none;
  background: #e5e7eb;
  border-radius: 50%;
  color: var(--text-secondary, #6b7280);
  cursor: pointer;
  font-size: 1.1rem;
  line-height: 1;
}

/* ── Scroll area ── */
.chat-scroll {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px 10px;
  scrollbar-width: thin;
  scrollbar-color: #c1c1c1 transparent;
}

.chat-status {
  text-align: center;
  color: var(--text-muted, #9ca3af);
  font-size: 0.8rem;
  padding: 10px 0;
}

.chat-status--muted {
  margin-top: 40px;
}

/* ── Time separator ── */
.time-sep {
  text-align: center;
  margin: 16px 0 12px;
  font-size: 0.72rem;
  color: #fff;
  background: rgba(0, 0, 0, 0.18);
  padding: 3px 12px;
  border-radius: 12px;
  display: inline-block;
}

/* ── Message row ── */
.msg-wrap {
  margin-bottom: 16px;
}

.msg {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}

.msg--own {
  flex-direction: row-reverse;
}

.msg--own .msg__main {
  align-items: flex-end;
}

.msg__avatar {
  flex-shrink: 0;
  width: 40px;
  height: 40px;
  border-radius: 10px;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 0.85rem;
  box-shadow: 0 2px 6px rgba(0, 0, 0, 0.08);
}

.msg__main {
  min-width: 0;
  max-width: 62%;
  display: flex;
  flex-direction: column;
}

.msg__name-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.msg__name {
  font-size: 0.75rem;
  color: var(--text-muted, #8e8e93);
}

.msg__time {
  font-size: 0.7rem;
  color: var(--text-muted, #b0b0b0);
}

.msg__bubble {
  position: relative;
  padding: 9px 13px;
  border-radius: 14px;
  font-size: 0.92rem;
  line-height: 1.55;
  word-break: break-word;
  white-space: pre-wrap;
  background: #fff;
  color: var(--text-primary, #1f2937);
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.06);
}

/* 左侧气泡：左上角小圆角，左侧尖角 */
.msg--other .msg__bubble {
  border-top-left-radius: 4px;
}

.msg--other .msg__bubble::before {
  content: '';
  position: absolute;
  left: -6px;
  top: 12px;
  border: 6px solid transparent;
  border-right-color: #fff;
}

/* 自己气泡：微信绿，右上角小圆角，右侧尖角 */
.msg--own .msg__bubble {
  background: #95ec69;
  border-top-right-radius: 4px;
}

.msg--own .msg__bubble::after {
  content: '';
  position: absolute;
  right: -6px;
  top: 12px;
  border: 6px solid transparent;
  border-left-color: #95ec69;
}

/* 机器人气泡 */
.msg--bot .msg__bubble {
  background: linear-gradient(135deg, #7b68ee, #9b6cff);
  color: #fff;
  border-top-left-radius: 4px;
}

.msg--bot .msg__bubble::before {
  content: '';
  position: absolute;
  left: -6px;
  top: 12px;
  border: 6px solid transparent;
  border-right-color: #7b68ee;
}

/* 消息图片 */
.msg__images {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 6px;
}

.msg__image {
  max-width: 200px;
  max-height: 200px;
  border-radius: 10px;
  border: 1px solid rgba(0, 0, 0, 0.08);
  object-fit: cover;
  display: block;
}

.msg__file {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 240px;
  padding: 6px 11px;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 10px;
  background: #fff;
  color: var(--brand-primary, #4a90d9);
  font-size: 0.8rem;
  text-decoration: none;
  transition: all 0.15s ease;
}

.msg__file:hover {
  border-color: var(--brand-primary, #4a90d9);
  background: rgba(74, 144, 217, 0.06);
}

.msg__file span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 大表情：去掉气泡底色与内边距，放大字号 */
.msg__bubble--big {
  background: transparent !important;
  box-shadow: none !important;
  padding: 0 !important;
}

.msg__bubble--big::before,
.msg__bubble--big::after {
  display: none !important;
}

.msg__text {
  margin: 0;
}

.msg__text--big {
  font-size: 3rem;
  line-height: 1.2;
}

/* 机器人消息内的 Markdown 渲染样式（气泡为紫底白字） */
.msg__md {
  line-height: 1.6;
  word-break: break-word;
}
.msg__md > :first-child {
  margin-top: 0;
}
.msg__md > :last-child {
  margin-bottom: 0;
}
.msg__md p {
  margin: 0 0 8px;
}
.msg__md strong,
.msg__md b {
  font-weight: 700;
}
.msg__md em {
  font-style: italic;
}
.msg__md h1,
.msg__md h2,
.msg__md h3,
.msg__md h4 {
  margin: 10px 0 6px;
  font-weight: 700;
  line-height: 1.3;
}
.msg__md h1 {
  font-size: 1.25rem;
}
.msg__md h2 {
  font-size: 1.15rem;
}
.msg__md h3,
.msg__md h4 {
  font-size: 1.05rem;
}
.msg__md ul,
.msg__md ol {
  margin: 0 0 8px;
  padding-left: 1.4em;
}
.msg__md li {
  margin: 2px 0;
}
.msg__md a {
  color: #fff;
  text-decoration: underline;
}
.msg__md code {
  background: rgba(255, 255, 255, 0.18);
  padding: 1px 5px;
  border-radius: 4px;
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', Menlo, monospace;
  font-size: 0.9em;
}
.msg__md pre {
  background: rgba(0, 0, 0, 0.28);
  padding: 10px 12px;
  border-radius: 8px;
  overflow-x: auto;
  margin: 0 0 8px;
}
.msg__md pre code {
  background: transparent;
  padding: 0;
}
.msg__md blockquote {
  margin: 0 0 8px;
  padding: 2px 10px;
  border-left: 3px solid rgba(255, 255, 255, 0.6);
  color: rgba(255, 255, 255, 0.85);
}
.msg__md hr {
  border: none;
  border-top: 1px solid rgba(255, 255, 255, 0.3);
  margin: 8px 0;
}
.msg__md table {
  border-collapse: collapse;
  margin: 0 0 8px;
  font-size: 0.9em;
}
.msg__md th,
.msg__md td {
  border: 1px solid rgba(255, 255, 255, 0.35);
  padding: 4px 8px;
}

.msg__deleted {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-style: italic;
  opacity: 0.7;
  color: var(--text-muted, #9ca3af);
}

.msg__quote {
  display: flex;
  gap: 8px;
  margin-bottom: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(0, 0, 0, 0.04);
  color: var(--text-muted, #6b7280);
}

.msg--bot .msg__quote {
  background: rgba(255, 255, 255, 0.16);
  color: rgba(255, 255, 255, 0.85);
}

.msg__quote-line {
  flex-shrink: 0;
  width: 3px;
  border-radius: 2px;
  background: var(--brand-primary, #4a90d9);
}

.msg--bot .msg__quote-line {
  background: rgba(255, 255, 255, 0.5);
}

.msg__quote-name {
  font-size: 0.76rem;
  font-weight: 600;
  margin-bottom: 2px;
}

.msg__quote-text {
  font-size: 0.78rem;
  line-height: 1.4;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.msg__state {
  font-size: 0.7rem;
  color: var(--text-muted, #b0b0b0);
  margin-top: 3px;
}

.msg__read {
  position: relative;
  color: var(--brand-primary, #4a90d9);
  cursor: pointer;
  margin-left: 2px;
}

.msg__read-pop {
  position: absolute;
  right: 0;
  bottom: 130%;
  min-width: 120px;
  max-height: 200px;
  overflow-y: auto;
  background: #fff;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 8px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12);
  padding: 6px;
  z-index: 20;
  text-align: left;
}

.msg__read-item {
  font-size: 0.78rem;
  color: var(--text-primary, #1f2937);
  padding: 3px 6px;
  border-radius: 4px;
}

.msg__read-item:hover {
  background: #f3f4f6;
}

.msg__read-empty {
  font-size: 0.75rem;
  color: var(--text-muted, #9ca3af);
  padding: 4px 6px;
}

.mention-inline {
  color: var(--brand-primary, #4a90d9);
  font-weight: 500;
}

/* ── Bot typing ── */
.bot-typing {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  margin: 8px 0 16px;
}

.bot-typing__avatar {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: linear-gradient(135deg, #7b68ee, #9b6cff);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 0.85rem;
}

.bot-typing__bubble {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 14px 16px;
  border-radius: 14px;
  background: #fff;
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.06);
  border-top-left-radius: 4px;
}

.bot-typing__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #a0a0a0;
  animation: bot-bounce 1.3s infinite ease-in-out;
}

.bot-typing__dot:nth-child(2) {
  animation-delay: 0.15s;
}

.bot-typing__dot:nth-child(3) {
  animation-delay: 0.3s;
}

@keyframes bot-bounce {
  0%, 60%, 100% {
    transform: translateY(0);
    opacity: 0.5;
  }
  30% {
    transform: translateY(-5px);
    opacity: 1;
  }
}

/* ── New message pill ── */
.new-pill {
  position: absolute;
  left: 50%;
  bottom: 16px;
  transform: translateX(-50%);
  border: none;
  background: var(--brand-primary, #4a90d9);
  color: #fff;
  font-size: 0.8rem;
  padding: 7px 16px;
  border-radius: 100px;
  cursor: pointer;
  box-shadow: 0 6px 18px rgba(74, 144, 217, 0.35);
  font-family: inherit;
}

.pill-enter-active,
.pill-leave-active {
  transition: opacity 0.2s ease, transform 0.2s ease;
}

.pill-enter-from,
.pill-leave-to {
  opacity: 0;
  transform: translateX(-50%) translateY(8px);
}

/* ── Composer ── */
.composer {
  flex-shrink: 0;
  border-top: 1px solid var(--border-default, #e8e8e8);
  padding: 12px 18px 14px;
  background: #f7f8fa;
  position: relative;
}

.composer__reply {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  padding: 8px 12px;
  background: #fff;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 8px;
  font-size: 0.8rem;
  color: var(--text-secondary, #4b5563);
}

.composer__reply-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.composer__reply-preview {
  color: var(--text-muted, #9ca3af);
}

.composer__reply-close {
  border: none;
  background: none;
  font-size: 1.2rem;
  line-height: 1;
  color: var(--text-muted, #9ca3af);
  cursor: pointer;
}

.composer__quick-actions {
  position: absolute;
  left: 8px;
  bottom: 7px;
  display: flex;
  align-items: center;
  gap: 2px;
  z-index: 2;
}

/* 待发送图片预览 */
.composer__file-input {
  display: none;
}

.composer__previews {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 8px;
}

.composer__preview {
  position: relative;
  width: 64px;
  height: 64px;
  border-radius: 10px;
  overflow: hidden;
  border: 1px solid var(--border-default);
  background: var(--surface-subtle);
}

.composer__preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.composer__preview video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.composer__preview-file {
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  padding: 4px;
  color: var(--text-secondary);
  background: #fff;
  box-sizing: border-box;
}

.composer__preview-file-name {
  max-width: 100%;
  font-size: 0.58rem;
  line-height: 1.2;
  color: var(--text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.composer__preview-remove {
  position: absolute;
  top: 2px;
  right: 2px;
  width: 18px;
  height: 18px;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 0;
  border: none;
  border-radius: 50%;
  color: #fff;
  background: rgba(15, 23, 42, 0.62);
  cursor: pointer;
  font-size: 0.8rem;
  line-height: 1;
}

.composer__preview-remove:hover {
  background: rgba(239, 68, 68, 0.9);
}

.composer__quick-btn {
  width: 28px;
  height: 28px;
  border: none;
  background: transparent;
  border-radius: 6px;
  color: var(--text-secondary, #6b7280);
  cursor: pointer;
  font-size: 1rem;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: background 0.12s;
}

.composer__quick-btn:hover,
.composer__quick-btn--active {
  background: #e5e7eb;
  color: var(--text-primary, #1f2937);
}

.emoji-panel {
  position: absolute;
  left: 18px;
  right: 18px;
  bottom: calc(100% - 4px);
  max-height: 220px;
  overflow-y: auto;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(36px, 1fr));
  gap: 2px;
  padding: 8px;
  background: #fff;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 12px;
  box-shadow: 0 10px 30px rgba(0, 0, 0, 0.14);
  z-index: 15;
}

.emoji-item {
  width: 36px;
  height: 36px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 1.3rem;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.12s;
}

.emoji-item:hover {
  background: #f1f2f4;
}

.composer__row {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  position: relative;
}

.composer__input-wrap {
  flex: 1;
  position: relative;
}

.composer__input {
  width: 100%;
  resize: none;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 10px;
  padding: 9px 12px 36px 12px;
  font-size: 0.9rem;
  line-height: 1.5;
  color: var(--text-primary, #1f2937);
  font-family: inherit;
  background: #fff;
  outline: none;
  transition: border-color 0.15s ease;
}

.composer__input:focus {
  border-color: var(--brand-primary, #4a90d9);
}

.send-btn {
  flex-shrink: 0;
  height: 40px;
  padding: 0 22px;
  border-radius: 8px;
}

.composer__hint {
  margin-top: 8px;
  font-size: 0.72rem;
  color: var(--text-muted, #9ca3af);
}

.composer__hint kbd,
.composer__hint code {
  display: inline-block;
  padding: 0 5px;
  font-family: inherit;
  font-size: 0.7rem;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 4px;
  background: #fff;
  color: var(--text-secondary, #6b7280);
}

/* ── Mention panel ── */
.mention-panel {
  position: absolute;
  left: 0;
  bottom: calc(100% + 8px);
  min-width: 180px;
  max-width: 260px;
  max-height: 220px;
  overflow-y: auto;
  background: #fff;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 10px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12);
  z-index: 10;
}

.mention-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  cursor: pointer;
  transition: background 0.12s;
}

.mention-item:hover,
.mention-item--active {
  background: #f3f4f6;
}

.mention-avatar {
  width: 28px;
  height: 28px;
  border-radius: 6px;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 0.72rem;
  font-weight: 600;
}

.mention-name {
  flex: 1;
  font-size: 0.84rem;
  color: var(--text-primary, #1f2937);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mention-role {
  font-size: 0.7rem;
  color: var(--text-muted, #9ca3af);
  background: #f3f4f6;
  padding: 1px 6px;
  border-radius: 6px;
}

/* ── Member list ── */
.member-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.member-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.15s;
}

.member-item:hover {
  background: #ededed;
}

.member-item--me {
  background: #e8f4ff;
}

.member-item--me:hover {
  background: #dcedff;
}

.member-item--owner {
  background: rgba(255, 215, 0, 0.08);
}

.member__avatar {
  flex-shrink: 0;
  width: 34px;
  height: 34px;
  border-radius: 8px;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 0.78rem;
}

.member__avatar--owner {
  box-shadow: 0 0 0 2px #fbbf24;
}

.member__avatar--bot {
  background: linear-gradient(135deg, #6d5efc, #9b6cff) !important;
}

/* 头像图片（覆盖在首字母兜底之上，圆角继承父级） */
.avatar-img {
  width: 100%;
  height: 100%;
  border-radius: inherit;
  object-fit: cover;
  display: block;
}

.avatar-img--lg {
  border-radius: 14px;
}

.member__info {
  min-width: 0;
  flex: 1;
}

.member__name {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 0.84rem;
  color: var(--text-primary, #1f2937);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.member__tag {
  font-size: 0.65rem;
  color: var(--brand-primary, #4a90d9);
  background: #e8f4ff;
  padding: 0 5px;
  border-radius: 4px;
}

.member__role {
  font-size: 0.72rem;
  color: var(--text-muted, #9ca3af);
  margin-top: 1px;
}

.sidebar-footer {
  flex-shrink: 0;
  padding: 10px;
  text-align: center;
  font-size: 0.72rem;
  color: var(--text-muted, #9ca3af);
  border-top: 1px solid var(--border-default, #f3f4f6);
}

/* ── Group info dialog content ── */
.group-info {
  padding: 8px 0;
}

.group-info__row {
  display: flex;
  justify-content: space-between;
  padding: 12px 0;
  border-bottom: 1px solid var(--border-default, #f3f4f6);
}

.group-info__row:last-child {
  border-bottom: none;
}

.group-info__label {
  font-size: 0.85rem;
  color: var(--text-muted, #6b7280);
}

.group-info__value {
  font-size: 0.85rem;
  color: var(--text-primary, #1f2937);
  font-weight: 500;
  max-width: 60%;
  text-align: right;
}

/* ── 个人资料卡 ── */
.profile-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  padding: 4px 0 8px;
}

.profile-card__avatar {
  width: 72px;
  height: 72px;
  border-radius: 14px;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 1.6rem;
  margin-bottom: 12px;
  overflow: hidden;
}

.profile-card__name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 1.05rem;
  font-weight: 600;
  color: var(--text-primary, #1f2937);
}

.profile-card__role {
  margin-top: 4px;
  font-size: 0.78rem;
  color: var(--text-muted, #6b7280);
}

.profile-card__row {
  display: flex;
  align-items: center;
  gap: 12px;
  width: 100%;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--border-default, #f3f4f6);
}

.profile-card__label {
  font-size: 0.82rem;
  color: var(--text-muted, #6b7280);
}

.profile-card__value {
  font-size: 0.85rem;
  color: var(--text-primary, #1f2937);
  font-weight: 500;
}

.profile-card__bio {
  width: 100%;
  margin-top: 12px;
  padding: 10px 12px;
  background: var(--bg-subtle, #f8fafc);
  border-radius: 8px;
  font-size: 0.84rem;
  line-height: 1.5;
  color: var(--text-secondary, #374151);
  white-space: pre-wrap;
  word-break: break-word;
}

/* ── Context menu ── */
.context-menu {
  position: fixed;
  min-width: 100px;
  background: #fff;
  border: 1px solid var(--border-default, #e5e7eb);
  border-radius: 8px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.12);
  z-index: 100;
  padding: 4px 0;
}

.context-item {
  padding: 8px 16px;
  font-size: 0.84rem;
  color: var(--text-primary, #1f2937);
  cursor: pointer;
  transition: background 0.12s;
}

.context-item:hover {
  background: #f3f4f6;
}

.context-item--danger:hover {
  background: #fef2f2;
  color: var(--el-color-danger, #ef4444);
}
</style>
