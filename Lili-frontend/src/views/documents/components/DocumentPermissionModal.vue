<script setup lang="ts">
import { ref, computed, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  fetchDocumentPermissions,
  grantDocumentPermission,
  updateDocumentPermission,
  revokeDocumentPermission,
  grantDocumentPermissionsBatch,
  type DocumentPermissionEntry,
  type DocumentPermissionLevel,
} from '@/api/document'
import { fetchGroupMembers, type GroupMemberItem } from '@/api/group'

const props = defineProps<{
  /** 当前文档 ID，为 null 时不加载 */
  documentId: number | null
  /** 当前文档名称（标题展示） */
  documentName: string
  /** 文档所属群组 ID，用于拉取可授权的成员列表 */
  groupId: number | null
  /** 当前登录用户 ID，用于从候选成员中排除自己 */
  currentUserId: number | null
  /** 文档上传者/所有者 ID——所有者天然全权限，必须从候选列表中排除 */
  uploaderUserId: number | null
  /** 文档上传者/所有者的显示名称（来自文档列表项），用于合成所有者条目时显示真实姓名 */
  uploaderDisplayName: string | null
  /** 文档上传者/所有者的用户编码（来自文档列表项） */
  uploaderUserCode: string | null
  /** 当前登录用户是否为该文档的所有者（上传者）；只有所有者才能授予 MANAGE 权限 */
  isOwner: boolean
  /** 当前登录用户是否能管理该文档的访问权限：文档所有者、文档 MANAGE 持有者、或群组群主/管理员。
   *  权限管理员可授权/撤销「仅查看」；「管理者」级别仅文档所有者可选。 */
  canManage: boolean
  /** 弹窗是否可见（v-model:visible） */
  visible: boolean
}>()

const emit = defineEmits<{
  'update:visible': [value: boolean]
  /** 权限发生变更，通知父组件刷新文档列表（可见范围计数） */
  changed: []
}>()

const loading = ref(false)
const submitting = ref(false)
const permissions = ref<DocumentPermissionEntry[]>([])
const members = ref<GroupMemberItem[]>([])

/** 待添加的成员与权限级别 */
const pendingUserIds = ref<number[]>([])
const pendingLevel = ref<DocumentPermissionLevel>('VIEW')
/** 一键授权全组时使用的权限级别 */
const batchLevel = ref<DocumentPermissionLevel>('VIEW')

/** 已授权的用户 ID 集合，用于从候选成员中剔除 */
const grantedUserIds = computed(() => new Set(permissions.value.map((p) => p.userId)))

/** 尚未授权的群组成员（排除：①已授权 ②当前登录用户自己 ③文档所有者），作为「添加成员」下拉的候选项 */
const candidateMembers = computed(() =>
  members.value.filter((m) => {
    if (grantedUserIds.value.has(m.userId)) return false
    if (m.userId === props.currentUserId) return false
    // 文档上传者/所有者天然拥有全部权限，不需要被"授权"，必须排除
    if (props.uploaderUserId !== null && m.userId === props.uploaderUserId) return false
    return true
  }),
)

/** 是否所有成员都已授权（用于禁用一键授权按钮） */
const allMembersGranted = computed(
  () => members.value.length > 0 && candidateMembers.value.length === 0,
)

function roleLabel(role: string): string {
  const r = (role || '').toUpperCase()
  if (r === 'OWNER') return '群主'
  if (r === 'ADMIN') return '管理员'
  return '成员'
}

function permissionLabel(level: DocumentPermissionLevel): string {
  return level === 'MANAGE' ? '管理者' : '仅查看'
}

function memberLabel(m: GroupMemberItem): string {
  return `${m.displayName || m.userCode}（${roleLabel(m.role)}）`
}

function entryLabel(entry: DocumentPermissionEntry): string {
  return entry.displayName || entry.userCode || `用户 #${entry.userId}`
}

function nameInitial(entry: DocumentPermissionEntry): string {
  const name = entryLabel(entry)
  return name.slice(0, 1).toUpperCase()
}

async function load() {
  if (props.documentId === null) return
  loading.value = true
  try {
    const permissionList = await fetchDocumentPermissions(props.documentId)
    members.value = []
    // 尝试拉取群成员列表（用于合成所有者名称 + 「添加成员」候选）；
    // 接口可能对普通成员无权限，失败不影响权限列表渲染
    if (props.groupId !== null) {
      try {
        members.value = await fetchGroupMembers(props.groupId)
      } catch {
        members.value = []
      }
    }

    // 合成所有者条目：后端只返回 document_permissions 表中的记录，所有者（上传者）不在该表中
    // 优先使用文档列表项携带的上传者名称（最可靠），其次从群成员列表中查找
    let result = [...permissionList]
    if (props.uploaderUserId !== null && !result.some((p) => p.isOwner)) {
      const ownerMember = members.value.find((m) => m.userId === props.uploaderUserId)
      result.unshift({
        documentId: props.documentId ?? 0,
        userId: props.uploaderUserId,
        userCode: props.uploaderUserCode ?? ownerMember?.userCode ?? null,
        displayName: props.uploaderDisplayName ?? ownerMember?.displayName ?? null,
        permission: 'MANAGE',
        grantedBy: null,
        isOwner: true,
      } satisfies DocumentPermissionEntry)
    }

    // 排序：所有者 > MANAGE > VIEW
    result.sort((a, b) => {
      if (a.isOwner !== b.isOwner) return a.isOwner ? -1 : 1
      if (a.permission === 'MANAGE' && b.permission !== 'MANAGE') return -1
      if (a.permission !== 'MANAGE' && b.permission === 'MANAGE') return 1
      return 0
    })

    permissions.value = result
  } catch (e) {
    ElMessage.error((e as Error).message || '加载文档权限失败')
  } finally {
    loading.value = false
  }
}

/** 添加选中的成员 */
async function handleAdd() {
  if (props.documentId === null || pendingUserIds.value.length === 0) return
  submitting.value = true
  try {
    if (pendingUserIds.value.length === 1) {
      await grantDocumentPermission(props.documentId, pendingUserIds.value[0]!, pendingLevel.value)
    } else {
      await grantDocumentPermissionsBatch(
        props.documentId,
        pendingLevel.value,
        [...pendingUserIds.value],
      )
    }
    ElMessage.success(`已授权 ${pendingUserIds.value.length} 位成员`)
    pendingUserIds.value = []
    await load()
    emit('changed')
  } catch (e) {
    ElMessage.error((e as Error).message || '授权失败')
  } finally {
    submitting.value = false
  }
}

/** 修改某个成员的权限级别 */
async function handleLevelChange(entry: DocumentPermissionEntry, level: DocumentPermissionLevel) {
  if (props.documentId === null || entry.permission === level) return
  submitting.value = true
  try {
    await updateDocumentPermission(props.documentId, entry.userId, level)
    entry.permission = level
    ElMessage.success(`已将「${entryLabel(entry)}」调整为${permissionLabel(level)}`)
    emit('changed')
  } catch (e) {
    ElMessage.error((e as Error).message || '修改权限失败')
    await load()
  } finally {
    submitting.value = false
  }
}

/** 撤销某个成员的访问权限 */
async function handleRevoke(entry: DocumentPermissionEntry) {
  if (props.documentId === null) return
  try {
    await ElMessageBox.confirm(
      `撤销后「${entryLabel(entry)}」将无法查看该文档，也无法在问答中检索到它的内容。`,
      '撤销访问权限',
      { confirmButtonText: '确认撤销', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  submitting.value = true
  try {
    await revokeDocumentPermission(props.documentId, entry.userId)
    permissions.value = permissions.value.filter((p) => p.userId !== entry.userId)
    ElMessage.success('已撤销访问权限')
    emit('changed')
  } catch (e) {
    ElMessage.error((e as Error).message || '撤销权限失败')
  } finally {
    submitting.value = false
  }
}

/** 一键授权给全组成员 */
async function handleGrantAll() {
  if (props.documentId === null) return
  try {
    await ElMessageBox.confirm(
      `将把「${props.documentName}」以「${permissionLabel(batchLevel.value)}」权限授予该群组的全部成员。`,
      '授权给全组成员',
      { confirmButtonText: '确认授权', cancelButtonText: '取消', type: 'info' },
    )
  } catch {
    return
  }
  submitting.value = true
  try {
    await grantDocumentPermissionsBatch(props.documentId, batchLevel.value)
    ElMessage.success('已授权给全组成员')
    await load()
    emit('changed')
  } catch (e) {
    ElMessage.error((e as Error).message || '批量授权失败')
  } finally {
    submitting.value = false
  }
}

function close() {
  emit('update:visible', false)
}

watch(
  () => props.visible,
  (v) => {
    if (v && props.documentId !== null) {
      pendingUserIds.value = []
      pendingLevel.value = 'VIEW'
      batchLevel.value = 'VIEW'
      load()
    } else {
      permissions.value = []
      members.value = []
    }
  },
)
</script>

<template>
  <el-dialog
    :model-value="visible"
    class="perm-dialog"
    :title="`访问权限 · ${documentName || '未命名文档'}`"
    width="560px"
    :append-to-body="false"
    :close-on-click-modal="true"
    :show-close="true"
    @update:model-value="(val: boolean) => { if (!val) close() }"
  >
    <div class="perm">
      <p class="perm__hint">
        该文档默认<strong>仅所有者可见</strong>。只有在此处被授权的成员，才能查看、下载文档，或在 AI
        问答中检索到它的内容。
      </p>

      <div v-if="loading" class="perm__loading">加载中…</div>

      <template v-else>
        <!-- 添加成员（仅权限管理员可见） -->
        <section v-if="canManage" class="perm__section">
          <h4 class="perm__section-title">添加成员</h4>
          <div class="perm__add-row">
            <el-select
              v-model="pendingUserIds"
              multiple
              collapse-tags
              collapse-tags-tooltip
              filterable
              class="perm__select"
              placeholder="选择要授权的群组成员"
              :disabled="submitting || candidateMembers.length === 0"
            >
              <el-option
                v-for="m in candidateMembers"
                :key="m.userId"
                :label="memberLabel(m)"
                :value="m.userId"
              />
            </el-select>
            <el-select v-model="pendingLevel" class="perm__level" :disabled="submitting">
              <el-option label="仅查看" value="VIEW" />
              <el-option label="管理者" value="MANAGE" :disabled="!isOwner" />
            </el-select>
            <button
              class="perm__btn perm__btn--primary"
              :disabled="submitting || pendingUserIds.length === 0"
              @click="handleAdd"
            >
              授权
            </button>
          </div>
          <p v-if="candidateMembers.length === 0 && members.length > 0" class="perm__empty-tip">
            群组内所有成员都已被授权
          </p>
        </section>

        <!-- 一键授权（仅权限管理员可见） -->
        <section v-if="canManage" class="perm__section perm__section--batch">
          <div class="perm__batch">
            <div class="perm__batch-text">
              <span class="perm__batch-title">授权给全组成员</span>
              <span class="perm__batch-desc">一次性把该文档开放给群组内所有成员</span>
            </div>
            <el-select v-model="batchLevel" class="perm__level" :disabled="submitting">
              <el-option label="仅查看" value="VIEW" />
              <el-option label="管理者" value="MANAGE" :disabled="!isOwner" />
            </el-select>
            <button
              class="perm__btn"
              :disabled="submitting || allMembersGranted"
              @click="handleGrantAll"
            >
              一键授权
            </button>
          </div>
        </section>

        <!-- 已授权列表 -->
        <section class="perm__section">
          <h4 class="perm__section-title">
            已授权成员
            <span class="perm__count">{{ permissions.length }} 人</span>
          </h4>

          <ul class="perm__list">
            <li v-for="entry in permissions" :key="entry.userId" class="perm__item" :class="{ 'perm__item--owner': entry.isOwner }">
              <span class="perm__avatar" :class="{ 'perm__avatar--owner': entry.isOwner }">{{ nameInitial(entry) }}</span>
              <div class="perm__meta">
                <span class="perm__name">{{ entryLabel(entry) }}</span>
                <span class="perm__sub">{{ entry.userCode ?? '—' }}</span>
              </div>
              <!-- 所有者标签 -->
              <span v-if="entry.isOwner" class="perm__tag perm__tag--owner">文档所有者</span>
              <!-- 非所有者：分「自己」和「别人」两种渲染 -->
              <template v-if="!entry.isOwner">
                <!-- 自己的条目：固定显示权限 + 退出按钮 -->
                <template v-if="entry.userId === currentUserId">
                  <span class="perm__fixed">{{ permissionLabel(entry.permission) }}</span>
                  <button
                    class="perm__btn perm__btn--danger"
                    :disabled="submitting"
                    @click="handleRevoke(entry)"
                  >
                    退出权限
                  </button>
                </template>
                <!-- 别人的条目：权限下拉（管理员可改）+ 撤销 -->
                <template v-else>
                  <el-select
                    :model-value="entry.permission"
                    class="perm__level perm__level--sm"
                    :disabled="submitting || !canManage"
                    @update:model-value="
                      (val: DocumentPermissionLevel) => handleLevelChange(entry, val)
                    "
                  >
                    <el-option label="仅查看" value="VIEW" />
                    <el-option label="管理者" value="MANAGE" :disabled="!isOwner" />
                  </el-select>
                  <button
                    v-if="canManage && (entry.permission !== 'MANAGE' || isOwner)"
                    class="perm__btn perm__btn--danger"
                    :disabled="submitting"
                    @click="handleRevoke(entry)"
                  >
                    撤销
                  </button>
                </template>
              </template>
              <!-- 所有者：固定显示管理者 -->
              <span v-else class="perm__fixed">管理者</span>
            </li>

            <li v-if="permissions.filter(p => !p.isOwner).length === 0" class="perm__item perm__item--empty">
              还没有授权给其他成员，当前只有所有者可见
            </li>
          </ul>
        </section>
      </template>
    </div>
  </el-dialog>
</template>

<style scoped>
.perm {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.perm__hint {
  margin: 0;
  padding: 10px 12px;
  font-size: 0.8rem;
  line-height: 1.6;
  color: var(--text-secondary);
  background: var(--surface-subtle);
  border-left: 3px solid var(--brand-primary);
  border-radius: 6px;
}

.perm__hint strong {
  color: var(--text-primary);
}

.perm__loading {
  padding: 28px 0;
  text-align: center;
  font-size: 0.85rem;
  color: var(--text-muted);
}

.perm__section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.perm__section-title {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin: 0;
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-size: 0.85rem;
  font-weight: 700;
  color: var(--text-primary);
}

.perm__count {
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.72rem;
  font-weight: 500;
  color: var(--text-muted);
}

.perm__add-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.perm__select {
  flex: 1;
  min-width: 0;
}

.perm__level {
  width: 108px;
  flex-shrink: 0;
}

.perm__level--sm {
  width: 96px;
}

.perm__empty-tip {
  margin: 0;
  font-size: 0.76rem;
  color: var(--text-muted);
}

.perm__section--batch {
  padding: 12px;
  background: var(--surface-subtle);
  border: 1px dashed var(--border-default);
  border-radius: 8px;
}

.perm__batch {
  display: flex;
  align-items: center;
  gap: 10px;
}

.perm__batch-text {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

.perm__batch-title {
  font-size: 0.83rem;
  font-weight: 600;
  color: var(--text-primary);
}

.perm__batch-desc {
  font-size: 0.74rem;
  color: var(--text-muted);
}

.perm__list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
  max-height: 280px;
  overflow-y: auto;
}

.perm__item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border: 1px solid var(--border-subtle);
  border-radius: 8px;
  background: var(--surface-white);
}

.perm__item--owner {
  background: var(--surface-accent);
  border-color: rgba(74, 144, 217, 0.24);
}

.perm__item--empty {
  justify-content: center;
  padding: 18px 10px;
  font-size: 0.78rem;
  color: var(--text-muted);
  border-style: dashed;
  background: transparent;
}

.perm__avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  flex-shrink: 0;
  border-radius: 50%;
  font-size: 0.78rem;
  font-weight: 700;
  color: var(--text-secondary);
  background: var(--surface-muted);
}

.perm__avatar--owner {
  color: #fff;
  background: var(--brand-primary);
}

.perm__meta {
  display: flex;
  flex-direction: column;
  gap: 1px;
  flex: 1;
  min-width: 0;
}

.perm__name {
  font-size: 0.83rem;
  font-weight: 600;
  color: var(--text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.perm__sub {
  font-family: 'JetBrains Mono', monospace;
  font-size: 0.7rem;
  color: var(--text-muted);
}

.perm__tag {
  padding: 2px 8px;
  border-radius: 100px;
  font-size: 0.7rem;
  font-weight: 600;
  white-space: nowrap;
}

.perm__tag--owner {
  color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.14);
}

.perm__fixed {
  width: 96px;
  flex-shrink: 0;
  text-align: center;
  font-size: 0.76rem;
  color: var(--text-muted);
}

.perm__btn {
  padding: 6px 14px;
  flex-shrink: 0;
  font-family: inherit;
  font-size: 0.78rem;
  font-weight: 600;
  color: var(--brand-primary);
  background: transparent;
  border: 1px solid rgba(74, 144, 217, 0.24);
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.15s ease;
  white-space: nowrap;
}

.perm__btn:hover:not(:disabled) {
  background: var(--surface-accent);
  border-color: var(--brand-primary);
}

.perm__btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.perm__btn--primary {
  color: #fff;
  background: var(--brand-primary);
  border-color: var(--brand-primary);
}

.perm__btn--primary:hover:not(:disabled) {
  filter: brightness(1.06);
  background: var(--brand-primary);
}

.perm__btn--danger {
  color: var(--el-color-danger);
  border-color: rgba(239, 68, 68, 0.24);
}

.perm__btn--danger:hover:not(:disabled) {
  background: rgba(239, 68, 68, 0.06);
  border-color: var(--el-color-danger);
}
</style>
