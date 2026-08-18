import { computed, type ComputedRef, type Ref } from 'vue'

/**
 * 引用条目最小约束：去重时需要 documentId / fileName / score。
 * 实际类型 {@link import('@/api/qa').CitationItem} 与
 * {@link import('@/types/assistant').AssistantCitationItem} 都满足该形状。
 */
export interface DedupeableCitation {
  documentId: number | null
  fileName: string
  score: number
}

/**
 * 按“同一文档”对引用列表去重，每份文档只保留匹配度最高的那一条。
 *
 * <p>去重键优先级：</p>
 * <ol>
 *   <li>有 {@code documentId} 时使用 {@code doc:<id>}，避免同名不同源被误并</li>
 *   <li>{@code documentId} 为空时回退到 {@code file:<normalizedName>}，
 *       归一化策略 = trim + toLowerCase，过滤掉大小写 / 前后空格的微小差异</li>
 * </ol>
 *
 * <p>同分时偏好更靠前的引用，保持排序稳定；输出顺序与首次出现顺序一致。</p>
 */
export function dedupeCitationsByDocument<T extends DedupeableCitation>(citations: readonly T[]): T[] {
  if (!citations || citations.length === 0) return []
  const bestByKey = new Map<string, T>()
  for (const c of citations) {
    const key = buildCitationKey(c)
    const current = bestByKey.get(key)
    if (!current || c.score > current.score) {
      bestByKey.set(key, c)
    }
  }
  const result: T[] = []
  const seen = new Set<string>()
  for (const c of citations) {
    const key = buildCitationKey(c)
    if (seen.has(key)) continue
    const winner = bestByKey.get(key)
    if (winner) {
      result.push(winner)
      seen.add(key)
    }
  }
  return result
}

/** Vue computed 包装：把 props / ref 中的引用列表去重后暴露给模板使用。 */
export function useDedupeCitations<T extends DedupeableCitation>(
  source: Ref<readonly T[] | undefined | null>,
): ComputedRef<T[]> {
  return computed(() => dedupeCitationsByDocument(source.value ?? []))
}

function buildCitationKey(c: DedupeableCitation): string {
  if (c.documentId !== null && c.documentId !== undefined) {
    return `doc:${c.documentId}`
  }
  const normalized = (c.fileName ?? '').trim().toLowerCase()
  return `file:${normalized}`
}
