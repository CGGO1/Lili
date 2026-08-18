import { computed, ref } from 'vue'
import type { ChatMediaKind } from '@/types/media'

/**
 * A file waiting to be sent (local preview + pending upload).
 */
export interface PendingMedia {
  id: string
  file: File
  kind: ChatMediaKind
  /** object URL for image/video preview, empty for plain files */
  preview: string
  name: string
}

export function detectKind(file: File): ChatMediaKind {
  if (file.type.startsWith('image/')) return 'image'
  if (file.type.startsWith('video/')) return 'video'
  return 'file'
}

/**
 * Shared picker state for chat composers.
 *
 * Zhipu GLM-4.6V-Flash cannot mix file / video / image in one request, so
 * adding a different media kind while attachments are pending is rejected.
 */
export function useChatMediaPicker() {
  const pendingMedia = ref<PendingMedia[]>([])
  const pendingKind = computed<ChatMediaKind | null>(
    () => pendingMedia.value[0]?.kind ?? null,
  )

  function addFiles(files: File[], onReject?: (message: string) => void): void {
    const currentKind = pendingKind.value
    for (const file of files) {
      const kind = detectKind(file)
      if (currentKind && kind !== currentKind) {
        onReject?.('一次只能上传图片、视频或文件中的一种，已忽略不匹配的文件')
        continue
      }
      const id = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`
      const preview =
        kind === 'image' || kind === 'video' ? URL.createObjectURL(file) : ''
      pendingMedia.value.push({ id, file, kind, preview, name: file.name })
    }
  }

  function removeMedia(id: string): void {
    const idx = pendingMedia.value.findIndex((p) => p.id === id)
    if (idx < 0) return
    const target = pendingMedia.value[idx]
    if (target?.preview) URL.revokeObjectURL(target.preview)
    pendingMedia.value.splice(idx, 1)
  }

  function clearMedia(): void {
    pendingMedia.value.forEach((p) => {
      if (p.preview) URL.revokeObjectURL(p.preview)
    })
    pendingMedia.value = []
  }

  return { pendingMedia, pendingKind, addFiles, removeMedia, clearMedia }
}
