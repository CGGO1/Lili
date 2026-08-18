/**
 * Chat media (image / video / file) attached to a message.
 */
export type ChatMediaKind = 'image' | 'video' | 'file'

export interface ChatMediaItem {
  /** media kind: image | video | file */
  kind: ChatMediaKind
  /** proxy URL (e.g. /api/files/...) or base64 data URL */
  url: string
}
