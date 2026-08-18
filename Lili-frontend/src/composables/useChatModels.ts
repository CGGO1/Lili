import { computed, onMounted, ref } from 'vue'
import { fetchChatModels, type ChatModelOption } from '@/api/chat'

/**
 * 模块级缓存：模型列表全局只需要拉取一次，
 * 问答页与助手页共享同一份数据，避免重复请求。
 */
const allModels = ref<ChatModelOption[]>([])
const defaultModel = ref<string>('')
const loaded = ref(false)
let inflight: Promise<void> | null = null

/** 对外暴露的模型列表：过滤掉 hidden 的视觉模型，避免用户手动选择 */
const models = computed(() => allModels.value.filter((m) => !m.hidden))

/** 用户上次选择的模型（跨页面、跨刷新保留） */
const STORAGE_KEY = 'lili.chat.selectedModel'

async function loadModels(): Promise<void> {
  if (loaded.value) return
  if (inflight) return inflight
  inflight = (async () => {
    try {
      const result = await fetchChatModels()
      allModels.value = result.models ?? []
      defaultModel.value = result.defaultModel ?? ''
      loaded.value = true
    } catch (error) {
      // 模型列表拉取失败不应阻塞对话：留空即可，后端会回落到默认模型。
      console.warn('[useChatModels] 获取模型列表失败，将使用后端默认模型', error)
    } finally {
      inflight = null
    }
  })()
  return inflight
}

/**
 * 对话模型选择器逻辑。
 *
 * 负责拉取可用模型列表、维护当前选中模型，并把选择结果持久化到 localStorage，
 * 使问答页与 AI 助手页共用同一个偏好。
 */
export function useChatModels() {
  const selectedModel = ref<string>(localStorage.getItem(STORAGE_KEY) ?? '')

  function selectModel(modelId: string) {
    selectedModel.value = modelId
    if (modelId) {
      localStorage.setItem(STORAGE_KEY, modelId)
    } else {
      localStorage.removeItem(STORAGE_KEY)
    }
  }

  onMounted(async () => {
    await loadModels()
    // 已保存的模型如果已从配置里下线，回落到默认模型，避免请求被后端白名单拒绝。
    const exists = models.value.some((item) => item.id === selectedModel.value)
    if (!selectedModel.value || !exists) {
      selectModel(defaultModel.value || models.value[0]?.id || '')
    }
  })

  return {
    models,
    defaultModel,
    selectedModel,
    selectModel,
    loadModels,
  }
}
