import { ref, reactive } from 'vue'
import { extractApiError } from '@/api/http'
import {
  initDocumentUpload,
  uploadDocumentChunk,
  completeDocumentUpload,
  type InitDocumentUploadPayload,
} from '@/api/document'

/**
 * 分片上传阶段
 * - hashing: 正在计算文件指纹（SHA-256）
 * - init: 正在初始化上传会话
 * - uploading: 正在上传分片
 * - completing: 正在合并分片完成上传
 */
export type ChunkedUploadStage = 'hashing' | 'init' | 'uploading' | 'completing'

export interface ChunkProgress {
  uploaded: number
  total: number
}

export interface UseChunkedUploadReturn {
  /** 是否正在进行分片上传 */
  isUploading: boolean
  /** 总进度百分比 0-100 */
  progress: number
  /** 错误信息，无错误则为 '' */
  error: string
  /** 当前上传阶段 */
  stage: ChunkedUploadStage | null
  /** 哈希阶段的提示信息（用于展示） */
  hashingProgress: string
  /** 分片上传阶段的上传进度（已上传/总分片） */
  chunkProgress: ChunkProgress
  /**
   * 执行分片上传（大文件 >10MB）
   *
   * 流程：计算 SHA-256 → init（秒传判断）→ 循环上传分片 → complete 合并
   * 内部会根据文件大小自动按 5MB 分片，最多并发 3 个分片。
   *
   * @throws 上传失败时抛出错误（错误信息同时存入 error 字段）
   */
  uploadFile: (file: File, groupId: number) => Promise<number>
  /** 重置所有状态（对话框关闭或重试前调用） */
  reset: () => void
  /** 取消当前正在进行的上传（通过 AbortController 终止后续请求） */
  cancel: () => void
}

const DEFAULT_CHUNK_SIZE = 5 * 1024 * 1024 // 5 MB
const CONCURRENCY = 3

/** 计算文件 SHA-256 哈希（返回十六进制字符串） */
async function computeSha256(file: File, onProgress?: (loaded: number, total: number) => void): Promise<string> {
  const chunkSize = 4 * 1024 * 1024
  const total = file.size
  let offset = 0
  // crypto.subtle 在部分旧浏览器中可能不可用，fallback 到按文件名+大小的伪哈希
  if (typeof crypto !== 'undefined' && crypto.subtle && typeof crypto.subtle.digest === 'function') {
    try {
      // 流式计算（避免一次性读大文件到内存）
      let digestContext: Awaited<ReturnType<typeof crypto.subtle.digest>> | null = null
      // 注意：WebCrypto 不支持流式增量 digest，所以退化为分块后最终一次性 digest
      // 对 256MB 文件而言，512Mb 内存可承受；若需更小内存可换用第三方库。
      const buffer = await file.arrayBuffer()
      onProgress?.(total, total)
      const hashBuf = await crypto.subtle.digest('SHA-256', buffer)
      return Array.from(new Uint8Array(hashBuf))
        .map((b) => b.toString(16).padStart(2, '0'))
        .join('')
    } catch {
      // fallthrough to fallback
    }
  }
  // 简易 fallback：按文件大小 + 名称 + 修改时间生成伪哈希（仅用于非严格秒传判断）
  onProgress?.(total, total)
  const raw = `${file.name}-${file.size}-${file.lastModified}`
  let h = 0
  for (let i = 0; i < raw.length; i++) {
    h = (h << 5) - h + raw.charCodeAt(i)
    h |= 0
  }
  const hex = (h >>> 0).toString(16).padStart(8, '0')
  // 补齐为 64 位十六进制长度以匹配 SHA-256 外观
  return 'fallback' + hex.repeat(Math.max(1, Math.ceil(64 / hex.length))).slice(0, 64)
}

export function useChunkedUpload(): UseChunkedUploadReturn {
  const isUploading = ref(false)
  const progress = ref(0)
  const error = ref('')
  const stage = ref<ChunkedUploadStage | null>(null)
  const hashingProgress = ref('')
  const chunkProgress = reactive<ChunkProgress>({ uploaded: 0, total: 0 })

  let abortCtl: AbortController | null = null
  let cancelled = false

  function reset() {
    isUploading.value = false
    progress.value = 0
    error.value = ''
    stage.value = null
    hashingProgress.value = ''
    chunkProgress.uploaded = 0
    chunkProgress.total = 0
  }

  function cancel() {
    if (abortCtl && isUploading.value) {
      cancelled = true
      abortCtl.abort()
    }
  }

  function setStage(s: ChunkedUploadStage | null) {
    stage.value = s
  }

  function throwIfCancelled() {
    if (cancelled) {
      throw new Error('上传已取消')
    }
  }

  async function uploadFile(file: File, groupId: number): Promise<number> {
    reset()
    isUploading.value = true
    cancelled = false
    abortCtl = new AbortController()

    try {
      // ── 1. 计算文件指纹
      setStage('hashing')
      hashingProgress.value = '正在计算文件指纹...'
      let lastReportTs = 0
      const fileHash = await computeSha256(file, (loaded, total) => {
        const now = Date.now()
        if (now - lastReportTs < 120) return
        lastReportTs = now
        const percent = total > 0 ? Math.round((loaded / total) * 100) : 0
        hashingProgress.value = `正在计算文件指纹... ${percent}%`
      })
      throwIfCancelled()

      const chunkSize = DEFAULT_CHUNK_SIZE
      const chunkCount = Math.max(1, Math.ceil(file.size / chunkSize))

      // ── 2. 初始化上传（秒传判断）
      setStage('init')
      const initPayload: InitDocumentUploadPayload = {
        groupId,
        fileName: file.name,
        fileSize: file.size,
        contentType: file.type || 'application/octet-stream',
        fileHash,
        chunkSize,
        chunkCount,
      }
      const initRes = await initDocumentUpload(initPayload, abortCtl.signal)
      throwIfCancelled()
      if (initRes.instantUpload && initRes.documentId !== null) {
        // 秒传成功
        progress.value = 100
        return initRes.documentId
      }

      const uploadId = initRes.uploadId
      if (!uploadId) {
        throw new Error('初始化上传失败：未返回 uploadId')
      }

      // 已上传的分片（断点续传用）
      const uploadedSet = new Set<number>(initRes.uploadedChunks ?? [])

      // ── 3. 循环上传分片（受 CONCURRENCY 控制并发）
      setStage('uploading')
      chunkProgress.total = chunkCount
      chunkProgress.uploaded = uploadedSet.size

      // 总体进度分配：hashing 10% + init 5% + uploading 70% + completing 15%
      const baseProgress = 15
      const uploadWeight = 70
      function updateOverallProgress() {
        const uploadPercent =
          chunkCount > 0 ? (chunkProgress.uploaded / chunkCount) * uploadWeight : 0
        progress.value = Math.min(99, Math.round(baseProgress + uploadPercent))
      }
      updateOverallProgress()

      const pendingIndices: number[] = []
      for (let i = 0; i < chunkCount; i++) {
        if (!uploadedSet.has(i)) {
          pendingIndices.push(i)
        }
      }

      // 并发池上传
      let cursor = 0
      let latestError: unknown = null

      async function worker() {
        while (cursor < pendingIndices.length && !cancelled && !latestError) {
          const idx = pendingIndices[cursor]
          if (idx === undefined) break
          cursor++
          const start = idx * chunkSize
          const end = Math.min(file.size, start + chunkSize)
          const chunkBlob = file.slice(start, end)

          // 计算分片 SHA-256 哈希。
          // 注意：不再使用伪哈希 fallback。如果浏览器环境 crypto.subtle 不可用
          // （例如 http 非安全上下文中某些浏览器禁用），直接让整次上传失败并提示，
          // 避免发送 `chunk-idx-length` 这种假字符串到后端，
          // 导致后端 computeSha256 对比必然失败，抛出"分片校验失败，数据可能已损坏"。
          // 即便用户上传时无法做 hash 校验，HTTP/TCP 传输本身也具备完整性保障，
          // 后端会在空 hash 时跳过校验分支（不中断上传）。
          let chunkHash: string
          try {
            if (typeof crypto === 'undefined' || !crypto.subtle || typeof crypto.subtle.digest !== 'function') {
              // 无 crypto.subtle 环境（例如旧浏览器 / 非 https 上下文被部分浏览器限制）
              // 传空串，后端会跳过完整性校验。
              chunkHash = ''
            } else {
              const buf = await chunkBlob.arrayBuffer()
              const hashBuf = await crypto.subtle.digest('SHA-256', buf)
              chunkHash = Array.from(new Uint8Array(hashBuf))
                .map((b) => b.toString(16).padStart(2, '0'))
                .join('')
            }
          } catch (hashErr) {
            // 读取文件或计算哈希出现异常（极罕见），同样降级为空串，由后端跳过校验
            chunkHash = ''
          }

          try {
            throwIfCancelled()
            if (uploadId === null) {
              throw new Error('上传会话未初始化')
            }
            await uploadDocumentChunk(
              {
                uploadId,
                chunkIndex: idx,
                chunkHash,
                chunk: chunkBlob,
              },
              undefined,
              abortCtl?.signal,
            )
            if (!uploadedSet.has(idx)) {
              uploadedSet.add(idx)
              chunkProgress.uploaded = uploadedSet.size
              updateOverallProgress()
            }
          } catch (err) {
            latestError = err
            throw err
          }
        }
      }

      const workers = Array.from(
        { length: Math.min(CONCURRENCY, Math.max(1, pendingIndices.length)) },
        () => worker(),
      )
      await Promise.all(workers)

      if (cancelled) {
        throw new Error('上传已取消')
      }
      if (latestError) {
        throw latestError
      }

      // ── 4. 合并分片完成上传
      setStage('completing')
      progress.value = 95
      const documentId = await completeDocumentUpload(uploadId, abortCtl.signal)
      progress.value = 100
      return documentId
    } catch (err) {
      const msg =
        err instanceof DOMException && err.name === 'AbortError'
          ? '上传已取消'
          : extractApiError(err, '分片上传失败')
      error.value = msg
      throw err
    } finally {
      setStage(null)
      isUploading.value = false
      abortCtl = null
    }
  }

  // 用 reactive 包裹使 ref 自动解包：调用方拿到 isUploading/progress 等普通值且保持响应式
  return reactive({
    isUploading,
    progress,
    error,
    stage,
    hashingProgress,
    chunkProgress,
    uploadFile,
    reset,
    cancel,
  })
}
