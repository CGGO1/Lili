<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { UploadFile, UploadFiles } from 'element-plus'
import { extractApiError } from '@/api/http'
import { uploadChatMedia } from '@/api/assistant'
import type { ChatMediaKind } from '@/types/media'
import {
  fetchOcrTypes,
  recognizeOcr,
  type OcrRecognizeResponse,
  type OcrType,
} from '@/api/ocr'
import OcrResultPanel from './components/OcrResultPanel.vue'

const router = useRouter()

const types = ref<OcrType[]>([])
const typesLoading = ref(false)
const selectedType = ref<string>('')
const fileList = ref<UploadFile[]>([])
const uploadedFiles = ref<{ uid: number; name: string; url: string; kind: ChatMediaKind }[]>([])
const recognizing = ref(false)
const result = ref<OcrRecognizeResponse | null>(null)
const errorMessage = ref('')

const MAX_FILES = 8
// 与 AI 助手一致的可上传格式：图片 + 常见文档（PDF/Word/Excel/PPT/文本）
const ACCEPT =
  'image/*,.pdf,.txt,.md,.csv,.json,.xls,.xlsx,.doc,.docx,.ppt,.pptx'

const currentKind = computed<ChatMediaKind | null>(() => uploadedFiles.value[0]?.kind ?? null)

async function loadTypes() {
  typesLoading.value = true
  try {
    types.value = await fetchOcrTypes()
    const first = types.value[0]
    if (first) {
      selectedType.value = first.typeCode
    }
  } catch (err) {
    errorMessage.value = extractApiError(err, '加载识别类型失败')
  } finally {
    typesLoading.value = false
  }
}

onMounted(loadTypes)

function detectKind(file: File): ChatMediaKind {
  if (file.type.startsWith('image/')) return 'image'
  return 'file'
}

async function handleChange(uploadFile: UploadFile) {
  const raw = uploadFile.raw
  if (!raw) return
  if (uploadedFiles.value.some((f) => f.uid === uploadFile.uid)) return

  const kind = detectKind(raw)
  if (currentKind.value && kind !== currentKind.value) {
    ElMessage.warning('一次只能上传图片或文件中的一种，已忽略不匹配的文件')
    return
  }

  // 先以「上传中」占位，完成后补充代理地址
  const entry: UploadFile = { ...uploadFile, status: 'uploading' }
  fileList.value.push(entry)

  try {
    const { url } = await uploadChatMedia(raw)
    const target = fileList.value.find((f) => f.uid === uploadFile.uid)
    if (target) {
      target.url = url
      target.status = 'success'
    }
    uploadedFiles.value.push({ uid: uploadFile.uid, name: raw.name, url, kind })
  } catch (err) {
    fileList.value = fileList.value.filter((f) => f.uid !== uploadFile.uid)
    ElMessage.error(extractApiError(err, '上传文件失败'))
  }
}

function handleRemove(file: UploadFile) {
  fileList.value = fileList.value.filter((f) => f.uid !== file.uid)
  uploadedFiles.value = uploadedFiles.value.filter((f) => f.uid !== file.uid)
}

function handleExceed() {
  ElMessage.warning(`最多上传 ${MAX_FILES} 个文件`)
}

function clearAll() {
  fileList.value = []
  uploadedFiles.value = []
  result.value = null
  errorMessage.value = ''
}

async function handleRecognize() {
  if (!selectedType.value) {
    ElMessage.warning('请选择识别类型')
    return
  }
  if (uploadedFiles.value.length === 0) {
    ElMessage.warning('请先上传至少一个图片/文件')
    return
  }
  recognizing.value = true
  errorMessage.value = ''
  result.value = null
  try {
    result.value = await recognizeOcr({
      recogTypeCode: selectedType.value,
      files: uploadedFiles.value.map((f) => ({ url: f.url, kind: f.kind, name: f.name })),
    })
    if (!result.value.success) {
      ElMessage.warning(result.value.errorMessage || '识别未通过质量校验，可查看详情并纠错')
    }
  } catch (err) {
    errorMessage.value = extractApiError(err, '识别失败')
    ElMessage.error(errorMessage.value)
  } finally {
    recognizing.value = false
  }
}
</script>

<template>
  <div class="ocr-page">
    <header class="ocr-page__header">
      <div>
        <h1 class="ocr-page__title">OCR 识别</h1>
        <p class="ocr-page__subtitle">
          上传任意图片、单据扫描件/照片或文档（PDF、Word、Excel、PPT、TXT/CSV/JSON/MD），自动提取其中的关键信息，输出 key 为中文、value 为值的 JSON；识别结果经
          LLM 裁判核对，不通过可一键纠错反馈。
        </p>
      </div>
      <el-button plain @click="router.push('/app/ocr/tasks')">识别历史</el-button>
    </header>

    <section class="ocr-card">
      <div class="ocr-card__row">
        <div class="ocr-card__field">
          <label class="ocr-card__label">识别类型</label>
          <el-select
            v-model="selectedType"
            placeholder="选择识别类型"
            :loading="typesLoading"
            style="width: 240px"
          >
            <el-option
              v-for="type in types"
              :key="type.typeCode"
              :label="type.typeName"
              :value="type.typeCode"
            />
          </el-select>
        </div>
        <div class="ocr-card__field">
          <label class="ocr-card__label">识别模型</label>
          <el-tag effect="plain" type="info">GLM-4.6V-Flash（原有视觉模型）</el-tag>
        </div>
      </div>

      <el-upload
        drag
        multiple
        :accept="ACCEPT"
        :auto-upload="false"
        :limit="MAX_FILES"
        :file-list="fileList"
        :on-change="handleChange"
        :on-remove="handleRemove"
        :on-exceed="handleExceed"
        list-type="picture-card"
        class="ocr-upload"
      >
        <div class="ocr-upload__hint">
          <div class="ocr-upload__icon">＋</div>
          <div>拖拽或点击上传图片/文档</div>
          <div class="ocr-upload__sub">
            图片 / PDF / Word / Excel / PPT / TXT 等，最多 {{ MAX_FILES }} 个，单个 ≤20MB
          </div>
        </div>
      </el-upload>

      <div class="ocr-card__actions">
        <el-button
          type="primary"
          size="large"
          :loading="recognizing"
          :disabled="uploadedFiles.length === 0"
          @click="handleRecognize"
        >
          {{ recognizing ? '识别中（多模型+裁判，约 10~30 秒）…' : '开始识别' }}
        </el-button>
        <el-button size="large" :disabled="recognizing" @click="clearAll">清空</el-button>
      </div>
    </section>

    <el-alert
      v-if="errorMessage && !result"
      :title="errorMessage"
      type="error"
      :closable="false"
      show-icon
    />

    <section v-if="result" class="ocr-card">
      <OcrResultPanel
        :task-id="result.taskId"
        :task-no="result.taskNo"
        :success="result.success"
        :quality-score="result.qualityScore"
        :confidence="result.confidence"
        :judge-passed="result.judgePassed"
        :best-result="result.bestResult"
        :all-results="result.allResults"
        :error-message="result.errorMessage"
        :raw-result-json="result.bestResult?.data ? JSON.stringify(result.bestResult.data) : null"
      />
    </section>
  </div>
</template>

<style scoped>
.ocr-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.ocr-page__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.ocr-page__title {
  font-size: 20px;
  font-weight: 700;
  color: var(--text-primary);
  margin: 0;
}

.ocr-page__subtitle {
  margin: 6px 0 0;
  color: var(--text-secondary);
  font-size: 13px;
  max-width: 720px;
  line-height: 1.6;
}

.ocr-card {
  background: var(--surface-white);
  border: 1px solid var(--border-default);
  border-radius: 12px;
  box-shadow: var(--shadow-xs);
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.ocr-card__row {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
}

.ocr-card__field {
  display: flex;
  align-items: center;
  gap: 10px;
}

.ocr-card__label {
  font-size: 13px;
  color: var(--text-secondary);
  font-weight: 500;
}

.ocr-upload :deep(.el-upload--picture-card),
.ocr-upload :deep(.el-upload-dragger) {
  width: 100%;
  height: auto;
  min-height: 150px;
  border-radius: 10px;
  border-style: dashed;
}

.ocr-upload :deep(.el-upload-list--picture-card) {
  width: 100%;
}

.ocr-upload__hint {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  color: var(--text-secondary);
  font-size: 14px;
  padding: 28px 0;
}

.ocr-upload__icon {
  font-size: 30px;
  font-weight: 300;
  color: var(--brand-primary);
  line-height: 1;
}

.ocr-upload__sub {
  font-size: 12px;
  color: var(--text-muted);
}

.ocr-card__actions {
  display: flex;
  gap: 10px;
}
</style>
