import http from './http'

// ─────────────────────────────────────────────
// 类型定义（对应后端 OcrController 的返回结构）
// ─────────────────────────────────────────────

/** 识别类型 */
export interface OcrType {
  id: number
  typeCode: string
  typeName: string
  description?: string | null
  defaultSchemaId?: number | null
  defaultPromptId?: number | null
  status?: number
  sortOrder?: number
}

/** 校验/裁判问题 */
export interface OcrIssue {
  field: string
  code: string
  message: string
}

/** 最优识别结果 */
export interface OcrBestResult {
  modelId: string
  modelName: string
  data: Record<string, unknown> | null
  qualityScore: number
  passed: boolean
  issues: OcrIssue[]
}

/** 各模型结果摘要 */
export interface OcrModelSummary {
  modelId: string
  modelName: string
  qualityScore: number
  passed: boolean
  success: boolean
  costAmount: number | null
  durationMs: number | null
  errorMessage?: string | null
}

/** 识别响应 */
export interface OcrRecognizeResponse {
  taskId: number
  taskNo: string
  success: boolean
  qualityScore: number
  confidence: number | null
  judgePassed: boolean | null
  totalDurationMs: number
  bestResult: OcrBestResult | null
  allResults: OcrModelSummary[]
  errorMessage?: string | null
}

/** 任务列表项 */
export interface OcrTaskItem {
  id: number
  taskNo: string
  recogTypeCode: string
  taskStatus: string
  bestModelId?: string | null
  bestModelName?: string | null
  resultData?: string | null
  qualityScore?: number | null
  confidence?: number | null
  judgePassed?: boolean | null
  issues?: string | null
  errorMessage?: string | null
  latencyMs?: number | null
  createdAt: string
}

/** 任务详情（含各模型结果） */
export interface OcrTaskDetail extends OcrTaskItem {
  results: OcrTaskResultItem[]
}

/** 各模型识别结果（详情） */
export interface OcrTaskResultItem {
  id: number
  modelId: string
  modelName: string
  resultData?: string | null
  qualityScore?: number | null
  passed?: boolean | null
  issues?: string | null
  success?: boolean | null
  errorMessage?: string | null
  costAmount?: number | null
  durationMs?: number | null
}

/** 纠错请求 */
export interface OcrCorrectionPayload {
  taskId: number
  correctedData: Record<string, unknown>
  correctionNote?: string
}

// ─────────────────────────────────────────────
// API 函数
// ─────────────────────────────────────────────

/** 识别类型列表 */
export async function fetchOcrTypes(): Promise<OcrType[]> {
  const { data } = await http.get<OcrType[]>('/ocr/types')
  return data
}

/** 文件识别（超时放宽到 5 分钟，等待多模型 + 裁判） */
export async function recognizeOcr(payload: {
  recogTypeCode: string
  /** 兼容旧调用：图片 data URL / 代理地址 */
  images?: string[]
  /** 推荐：上传 /api/files/chat-media 后得到的代理地址 + 媒体类型 */
  files?: { url: string; kind: string; name?: string }[]
  groupId?: number
}): Promise<OcrRecognizeResponse> {
  const { data } = await http.post<OcrRecognizeResponse>('/ocr/recognize', payload, {
    timeout: 300000,
  })
  return data
}

/** 我的识别任务列表 */
export async function fetchOcrTasks(): Promise<OcrTaskItem[]> {
  const { data } = await http.get<OcrTaskItem[]>('/ocr/tasks')
  return data
}

/** 识别任务详情 */
export async function fetchOcrTask(taskId: number): Promise<OcrTaskDetail> {
  const { data } = await http.get<OcrTaskDetail>(`/ocr/tasks/${taskId}`)
  return data
}

/** 人工纠错（反馈闭环） */
export async function submitOcrCorrection(payload: OcrCorrectionPayload): Promise<{
  id: number
  taskId: number
  usedAsExample: boolean
}> {
  const { data } = await http.post<{ id: number; taskId: number; usedAsExample: boolean }>(
    '/ocr/corrections',
    payload,
  )
  return data
}
