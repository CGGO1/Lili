<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import {
  acceptInvitation,
  approveJoinRequest,
  createGroup,
  createInvitation,
  deleteGroup,
  fetchMyJoinRequests,
  fetchMySentInvitations,
  fetchGroupMembers,
  fetchGroups,
  fetchOwnerJoinRequests,
  leaveGroup,
  rejectInvitation,
  rejectJoinRequest,
  removeGroupMember,
  submitJoinRequest,
  updateMemberRole,
  type GroupItem,
  type GroupMemberItem,
  type JoinRequestItem,
  type MySentInvitationItem,
  type OwnerJoinRequestItem,
} from '@/api/group'
import { fetchDocuments, type DocGraphInfo } from '@/api/graph'
import { extractApiError } from '@/api/http'
import PageHeaderHero from '@/components/layout/PageHeaderHero.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import GroupStatsBar from './components/GroupStatsBar.vue'
import InvitationsTab from './components/InvitationsTab.vue'
import OwnedGroupsTab from './components/OwnedGroupsTab.vue'
import JoinedGroupsTab from './components/JoinedGroupsTab.vue'
import MyRequestsTab from './components/MyRequestsTab.vue'
import CreateGroupModal from './components/modals/CreateGroupModal.vue'
import JoinGroupModal from './components/modals/JoinGroupModal.vue'
import GroupManageModal from './components/modals/GroupManageModal.vue'

const appStore = useAppStore()
const authStore = useAuthStore()
const router = useRouter()

// ── Core data ──
const ownedGroups = computed(() => appStore.ownedGroups)
const joinedGroups = computed(() => appStore.joinedGroups)
const pendingInvitations = computed(() => appStore.pendingInvitations)
const myJoinRequests = ref<JoinRequestItem[]>([])
const mySentInvitations = ref<MySentInvitationItem[]>([])

// ── Lazily loaded data ──
const groupMembers = ref<GroupMemberItem[]>([])
const ownerJoinRequests = ref<OwnerJoinRequestItem[]>([])

// ── UI state ──
const activeTab = ref<'invitations' | 'owned' | 'joined' | 'requests' | 'graph'>('invitations')
const isInitialLoading = ref(true)
const feedback = ref('')
const error = ref('')

// ── 图谱 Tab：列出各小组下已生成图谱的文档（按文件名） ──
const allMyGroups = computed(() => [...ownedGroups.value, ...joinedGroups.value])
const graphGroupId = ref<number | null>(null)
const groupGraphDocs = ref<DocGraphInfo[]>([])
const graphLoading = ref(false)
const graphError = ref('')

async function loadGroupGraphs(groupId: number) {
  graphLoading.value = true
  graphError.value = ''
  try {
    groupGraphDocs.value = await fetchDocuments(groupId)
  } catch (err) {
    groupGraphDocs.value = []
    graphError.value = extractApiError(err, '加载文档图谱列表失败')
  } finally {
    graphLoading.value = false
  }
}

function onGraphGroupChange(groupId: number) {
  loadGroupGraphs(groupId)
}

function goGraph(doc: DocGraphInfo) {
  if (graphGroupId.value == null) return
  router.push({
    path: '/app/graph',
    query: { groupId: String(graphGroupId.value), docId: String(doc.documentId) },
  })
}

// ── Modal visibility ──
const showCreateModal = ref(false)
const showJoinModal = ref(false)
const showManageModal = ref(false)
const manageMode = ref<'owner' | 'admin' | 'member'>('member')
const focusedGroup = ref<GroupItem | null>(null)

// ── Action loading ──
const actionIds = reactive({
  invitation: new Set<number>(),
  joinRequest: new Set<number>(),
  leaving: new Set<number>(),
  deleting: new Set<number>(),
  removing: new Set<string>(),
  roleUpdating: new Set<string>(),
})
const isCreating = ref(false)
const isJoining = ref(false)
const isInviting = ref(false)
const isMembersLoading = ref(false)
const isRequestsLoading = ref(false)
const isMyRequestsLoading = ref(false)

const currentUserLabel = computed(() => authStore.currentUser?.displayName ?? '用户')
const currentUserIdLabel = computed(() => authStore.currentUser?.userId?.toString() ?? '--')
const totalRequestCount = computed(() => myJoinRequests.value.length + mySentInvitations.value.length)

function computeDefaultTab() {
  if (pendingInvitations.value.length > 0) return 'invitations'
  if (ownedGroups.value.length > 0) return 'owned'
  return 'joined'
}

// ── Lifecycle ──
watch(
  () => authStore.currentUser?.userId,
  () => { void loadInitialData() },
  { immediate: true },
)

async function loadInitialData() {
  isInitialLoading.value = true
  error.value = ''
  try {
    const [result, requests, sent] = await Promise.all([fetchGroups(), fetchMyJoinRequests(), fetchMySentInvitations()])
    appStore.applyGroupQueryResult(result)
    myJoinRequests.value = requests
    mySentInvitations.value = sent
    activeTab.value = computeDefaultTab()
  } catch (err) {
    error.value = extractApiError(err, '加载协作小组数据失败')
  } finally {
    isInitialLoading.value = false
  }
}

async function refreshWorkspace() {
  try {
    const [result, requests, sent] = await Promise.all([fetchGroups(), fetchMyJoinRequests(), fetchMySentInvitations()])
    appStore.applyGroupQueryResult(result)
    myJoinRequests.value = requests
    mySentInvitations.value = sent
  } catch (err) {
    error.value = extractApiError(err, '刷新数据失败')
  }
}

// ── Tab switching ──
function handleSelectTab(tab: string) {
  activeTab.value = tab as 'invitations' | 'owned' | 'joined' | 'requests' | 'graph'
  feedback.value = ''
  error.value = ''
  // 进入图谱 Tab：默认选中第一个小组并加载其文档图谱列表
  if (tab === 'graph' && graphGroupId.value == null && allMyGroups.value.length > 0) {
    graphGroupId.value = allMyGroups.value[0].groupId
    loadGroupGraphs(graphGroupId.value)
  }
}

// ── Invitations ──
async function handleAcceptInvitation(invitationId: number) {
  const invitation = pendingInvitations.value.find((i) => i.invitationId === invitationId)
  actionIds.invitation.add(invitationId)
  error.value = ''
  feedback.value = ''
  try {
    await acceptInvitation(invitationId)
    feedback.value = '已接受邀请，该小组已加入「我加入的组」。'
    await refreshWorkspace()
    if (invitation && joinedGroups.value.length > 0) {
      activeTab.value = 'joined'
    }
  } catch (err) {
    error.value = extractApiError(err, '接受邀请失败')
  } finally {
    actionIds.invitation.delete(invitationId)
  }
}

async function handleRejectInvitation(invitationId: number) {
  actionIds.invitation.add(invitationId)
  error.value = ''
  feedback.value = ''
  try {
    await rejectInvitation(invitationId)
    feedback.value = '已拒绝邀请。'
    await refreshWorkspace()
  } catch (err) {
    error.value = extractApiError(err, '拒绝邀请失败')
  } finally {
    actionIds.invitation.delete(invitationId)
  }
}

// ── Create group ──
async function handleCreateGroup(payload: { name: string; description?: string }) {
  isCreating.value = true
  error.value = ''
  feedback.value = ''
  try {
    const groupId = await createGroup(payload)
    showCreateModal.value = false
    await refreshWorkspace()
    activeTab.value = 'owned'
    feedback.value = `已创建小组「${payload.name}」。`
    appStore.setCurrentGroupId(groupId)
  } catch (err) {
    error.value = extractApiError(err, '创建小组失败')
  } finally {
    isCreating.value = false
  }
}

// ── Join group ──
async function handleSubmitJoinRequest(groupCode: string) {
  isJoining.value = true
  error.value = ''
  feedback.value = ''
  try {
    await submitJoinRequest(groupCode)
    showJoinModal.value = false
    myJoinRequests.value = await fetchMyJoinRequests()
    feedback.value = `已提交加入申请（组织 ID: ${groupCode}），等待管理员审批。`
  } catch (err) {
    error.value = extractApiError(err, '提交加入申请失败')
  } finally {
    isJoining.value = false
  }
}

// ── Manage group ──
function resolveMode(group: GroupItem | null | undefined): 'owner' | 'admin' | 'member' {
  if (!group) return 'member'
  if (group.role === 'OWNER') return 'owner'
  if (group.role === 'ADMIN') return 'admin'
  return 'member'
}

async function openManageModal(groupId: number, fallbackMode: 'owner' | 'member') {
  const group = fallbackMode === 'owner'
    ? ownedGroups.value.find((g) => g.groupId === groupId)
    : joinedGroups.value.find((g) => g.groupId === groupId)
  if (!group) return

  focusedGroup.value = group
  manageMode.value = resolveMode(group)
  showManageModal.value = true
  groupMembers.value = []
  ownerJoinRequests.value = []

  if (manageMode.value === 'owner' || manageMode.value === 'admin') {
    await Promise.all([loadMembers(groupId), loadJoinRequests(groupId)])
  }
}

async function loadMembers(groupId: number) {
  isMembersLoading.value = true
  try {
    groupMembers.value = await fetchGroupMembers(groupId)
  } catch (err) {
    groupMembers.value = []
    error.value = extractApiError(err, '加载成员失败')
  } finally {
    isMembersLoading.value = false
  }
}

async function loadJoinRequests(groupId: number) {
  isRequestsLoading.value = true
  try {
    ownerJoinRequests.value = await fetchOwnerJoinRequests(groupId)
  } catch (err) {
    ownerJoinRequests.value = []
    error.value = extractApiError(err, '加载加入申请失败')
  } finally {
    isRequestsLoading.value = false
  }
}

// ── Invite member ──
async function handleInviteMember(payload: { userId: number; role: string }) {
  if (!focusedGroup.value) return
  isInviting.value = true
  error.value = ''
  feedback.value = ''
  try {
    await createInvitation(focusedGroup.value.groupId, payload.userId, payload.role)
    const roleLabel = payload.role === 'ADMIN' ? '管理员' : '成员'
    feedback.value = `已向用户 #${payload.userId} 发出邀请（角色：${roleLabel}）。`
  } catch (err) {
    error.value = extractApiError(err, '发起邀请失败')
  } finally {
    isInviting.value = false
  }
}

// ── Update member role ──
async function handleUpdateMemberRole(payload: { userId: number; role: string }) {
  if (!focusedGroup.value) return
  const key = `${focusedGroup.value.groupId}:${payload.userId}`
  actionIds.roleUpdating.add(key)
  error.value = ''
  feedback.value = ''
  try {
    await updateMemberRole(focusedGroup.value.groupId, payload.userId, payload.role)
    await loadMembers(focusedGroup.value.groupId)
    const roleLabel = payload.role === 'ADMIN' ? '管理员' : '成员'
    feedback.value = `已将成员 #${payload.userId} 设为${roleLabel}。`
  } catch (err) {
    error.value = extractApiError(err, '修改角色失败')
  } finally {
    actionIds.roleUpdating.delete(key)
  }
}

// ── Remove member ──
async function handleRemoveMember(userId: number) {
  if (!focusedGroup.value) return
  const key = `${focusedGroup.value.groupId}:${userId}`
  actionIds.removing.add(key)
  error.value = ''
  feedback.value = ''
  try {
    await removeGroupMember(focusedGroup.value.groupId, userId)
    await loadMembers(focusedGroup.value.groupId)
    feedback.value = `已移除成员 #${userId}。`
    await refreshWorkspace()
  } catch (err) {
    error.value = extractApiError(err, '移除成员失败')
  } finally {
    actionIds.removing.delete(key)
  }
}

// ── Join requests ──
async function handleApproveRequest(requestId: number) {
  if (!focusedGroup.value) return
  actionIds.joinRequest.add(requestId)
  error.value = ''
  feedback.value = ''
  try {
    await approveJoinRequest(focusedGroup.value.groupId, requestId)
    await loadJoinRequests(focusedGroup.value.groupId)
    await loadMembers(focusedGroup.value.groupId)
    feedback.value = '已通过加入申请。'
    await refreshWorkspace()
  } catch (err) {
    error.value = extractApiError(err, '通过申请失败')
  } finally {
    actionIds.joinRequest.delete(requestId)
  }
}

async function handleRejectRequest(requestId: number) {
  if (!focusedGroup.value) return
  actionIds.joinRequest.add(requestId)
  error.value = ''
  feedback.value = ''
  try {
    await rejectJoinRequest(focusedGroup.value.groupId, requestId)
    await loadJoinRequests(focusedGroup.value.groupId)
    feedback.value = '已拒绝加入申请。'
  } catch (err) {
    error.value = extractApiError(err, '拒绝申请失败')
  } finally {
    actionIds.joinRequest.delete(requestId)
  }
}

// ── Leave group ──
async function handleLeaveGroup(groupId: number) {
  const group = joinedGroups.value.find((g) => g.groupId === groupId)
  if (!group) return

  try {
    await ElMessageBox.confirm(
      `确定要退出「${group.groupName}」吗？退出后你将无法访问该小组的文档和问答。`,
      '确认退出',
      { confirmButtonText: '退出', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return // user cancelled
  }

  actionIds.leaving.add(groupId)
  error.value = ''
  feedback.value = ''
  try {
    await leaveGroup(groupId)
    showManageModal.value = false
    feedback.value = `已退出小组「${group.groupName}」。`
    await refreshWorkspace()
  } catch (err) {
    error.value = extractApiError(err, '退出小组失败')
  } finally {
    actionIds.leaving.delete(groupId)
  }
}

// ── Delete group ──
async function handleDeleteGroup(groupId: number) {
  const group = ownedGroups.value.find((g) => g.groupId === groupId)
  if (!group) return

  try {
    await ElMessageBox.confirm(
      `确定要彻底删除「${group.groupName}」吗？删除后该小组的聊天室、文档、问答记录、成员等所有数据都将被永久清除，且不可恢复。`,
      '彻底删除小组',
      { confirmButtonText: '彻底删除', cancelButtonText: '取消', type: 'warning', confirmButtonClass: 'el-button--danger' },
    )
  } catch {
    return // user cancelled
  }

  actionIds.deleting.add(groupId)
  error.value = ''
  feedback.value = ''
  try {
    await deleteGroup(groupId)
    showManageModal.value = false
    feedback.value = `已彻底删除小组「${group.groupName}」。`
    if (focusedGroup.value?.groupId === groupId) {
      focusedGroup.value = null
      showManageModal.value = false
    }
    await refreshWorkspace()
    if (ownedGroups.value.length === 0 && joinedGroups.value.length > 0) {
      activeTab.value = 'joined'
    }
  } catch (err) {
    error.value = extractApiError(err, '删除小组失败')
  } finally {
    actionIds.deleting.delete(groupId)
  }
}
</script>

<template>
  <div class="groups-page">
    <!-- Hero -->
    <PageHeaderHero
      eyebrow="协作小组"
      title="我的组"
      :description="isInitialLoading ? '正在加载协作空间数据...' : '管理你的知识库协作空间，创建或加入小组进行文档协同'"
    >
      <template #actions>
        <div class="groups-page__identity">
          <span>{{ currentUserLabel }}</span>
          <small>ID: {{ currentUserIdLabel }}</small>
        </div>
      </template>
    </PageHeaderHero>

    <!-- Feedback -->
    <div v-if="feedback || error" class="groups-feedback">
      <p v-if="feedback" class="feedback feedback--success">{{ feedback }}</p>
      <p v-if="error" class="feedback feedback--error">{{ error }}</p>
    </div>

    <!-- Loading -->
    <div v-if="isInitialLoading" class="groups-loading">
      <div class="spinner"></div>
      <p>正在加载协作空间...</p>
    </div>

    <template v-else>
      <!-- Stats bar -->
      <GroupStatsBar
        :owned-count="ownedGroups.length"
        :joined-count="joinedGroups.length"
        :invitation-count="pendingInvitations.length"
        :request-count="totalRequestCount"
        :active-tab="activeTab"
        @select-tab="handleSelectTab"
      />

      <!-- Layout Header (Tabs + Toolbar) -->
      <div class="groups-layout-header">
        <!-- Tabs -->
        <div class="groups-tabs">
          <button
            class="tab-btn"
            :class="{ 'is-active': activeTab === 'owned' }"
            type="button"
            @click="handleSelectTab('owned')"
          >
            我拥有的组
            <span class="tab-btn__count">{{ ownedGroups.length }}</span>
          </button>
          <button
            class="tab-btn"
            :class="{ 'is-active': activeTab === 'joined' }"
            type="button"
            @click="handleSelectTab('joined')"
          >
            我加入的组
            <span class="tab-btn__count">{{ joinedGroups.length }}</span>
          </button>
          <button
            class="tab-btn"
            :class="{ 'is-active': activeTab === 'invitations' }"
            type="button"
            @click="handleSelectTab('invitations')"
          >
            待处理邀请
            <span v-if="pendingInvitations.length > 0" class="tab-btn__count tab-btn__count--warn">
              {{ pendingInvitations.length }}
            </span>
          </button>
          <button
            class="tab-btn"
            :class="{ 'is-active': activeTab === 'requests' }"
            type="button"
            @click="handleSelectTab('requests')"
          >
            我的申请
            <span class="tab-btn__count">{{ totalRequestCount }}</span>
          </button>
          <button
            class="tab-btn"
            :class="{ 'is-active': activeTab === 'graph' }"
            type="button"
            @click="handleSelectTab('graph')"
          >
            图谱
          </button>
        </div>

        <!-- Toolbar Actions -->
        <div class="groups-toolbar">
          <button class="modern-action-btn modern-action-btn--primary" @click="showCreateModal = true">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path stroke-linecap="round" stroke-linejoin="round" d="M12 4v16m8-8H4" />
            </svg>
            创建小组
          </button>
          <button class="modern-action-btn" @click="showJoinModal = true">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path stroke-linecap="round" stroke-linejoin="round" d="M18 9v3m0 0v3m0-3h3m-3 0h-3m-2-5a4 4 0 11-8 0 4 4 0 018 0zM3 20a6 6 0 0112 0v1H3v-1z" />
            </svg>
            加入小组
          </button>
        </div>
      </div>

      <!-- Tab content -->
      <div class="groups-tab-content">
        <InvitationsTab
          v-if="activeTab === 'invitations'"
          :items="pendingInvitations"
          :action-ids="actionIds.invitation"
          @accept="handleAcceptInvitation"
          @reject="handleRejectInvitation"
        />
        <OwnedGroupsTab
          v-if="activeTab === 'owned'"
          :items="ownedGroups"
          @manage="(id: number) => openManageModal(id, 'owner')"
          @delete="handleDeleteGroup"
        />
        <JoinedGroupsTab
          v-if="activeTab === 'joined'"
          :items="joinedGroups"
          :leaving-ids="actionIds.leaving"
          @view="(id: number) => openManageModal(id, 'member')"
          @leave="handleLeaveGroup"
        />
        <MyRequestsTab
          v-if="activeTab === 'requests'"
          :items="myJoinRequests"
          :sent-invitations="mySentInvitations"
        />
        <div v-if="activeTab === 'graph'" class="graph-tab">
          <el-card shadow="never" class="graph-tab__card">
            <div class="graph-tab__bar">
              <span class="graph-tab__label">协作小组</span>
              <el-select
                v-model="graphGroupId"
                placeholder="选择协作小组"
                style="width: 280px"
                :disabled="allMyGroups.length === 0"
                @change="onGraphGroupChange"
              >
                <el-option
                  v-for="g in allMyGroups"
                  :key="g.groupId"
                  :label="g.groupName"
                  :value="g.groupId"
                />
              </el-select>
            </div>

            <div v-if="allMyGroups.length === 0" class="graph-tab__state">
              你还没有加入任何协作小组，无法查看知识图谱。
            </div>
            <div v-else-if="graphLoading" class="graph-tab__state">加载中…</div>
            <div v-else-if="graphError" class="graph-tab__state graph-tab__state--error">
              {{ graphError }}
            </div>
            <div v-else-if="groupGraphDocs.length === 0" class="graph-tab__state">
              该小组暂无已生成图谱的文档。文档处理完成（READY）后会自动生成图谱。
            </div>
            <ul v-else class="graph-tab__list">
              <li
                v-for="d in groupGraphDocs"
                :key="d.documentId"
                class="graph-tab__item"
                @click="goGraph(d)"
              >
                <div class="graph-tab__meta">
                  <span class="graph-tab__name" :title="d.fileName">{{ d.fileName }}</span>
                  <span class="muted">{{ d.nodeCount }} 节点</span>
                </div>
                <el-button size="small" type="primary" @click.stop="goGraph(d)">查看图谱</el-button>
              </li>
            </ul>
          </el-card>
        </div>
      </div>
    </template>

    <!-- Modals -->
    <CreateGroupModal
      v-model:visible="showCreateModal"
      :loading="isCreating"
      @submit="handleCreateGroup"
    />
    <JoinGroupModal
      v-model:visible="showJoinModal"
      :loading="isJoining"
      @submit="handleSubmitJoinRequest"
    />
    <GroupManageModal
      v-model:visible="showManageModal"
      :mode="manageMode"
      :group="focusedGroup"
      :members="groupMembers"
      :requests="ownerJoinRequests"
      :is-members-loading="isMembersLoading"
      :is-requests-loading="isRequestsLoading"
      :is-inviting="isInviting"
      :removing-keys="actionIds.removing"
      :role-updating-keys="actionIds.roleUpdating"
      :request-action-ids="actionIds.joinRequest"
      @remove-member="handleRemoveMember"
      @approve-request="handleApproveRequest"
      @reject-request="handleRejectRequest"
      @invite-member="handleInviteMember"
      @update-member-role="handleUpdateMemberRole"
      @leave-group="() => { if (focusedGroup) handleLeaveGroup(focusedGroup.groupId) }"
    />
  </div>
</template>

<style scoped>
/* Push the hero further apart from stats for clear visual hierarchy */
.groups-page :deep(.page-header-hero) {
  margin-bottom: 36px;
}

/* Feedback */
.groups-feedback {
  margin-bottom: 8px;
}

.feedback {
  margin: 0 0 8px;
  padding: 10px 14px;
  border-radius: var(--radius-sm);
  font-size: 0.86rem;
  line-height: 1.5;
}

.feedback--success {
  background: rgba(16, 185, 129, 0.08);
  color: #10b981;
  border: 1px solid rgba(16, 185, 129, 0.15);
}

.feedback--error {
  background: rgba(239, 68, 68, 0.08);
  color: #ef4444;
  border: 1px solid rgba(239, 68, 68, 0.15);
}

/* Loading */
.groups-loading {
  text-align: center;
  padding: 80px 24px;
}

.groups-loading p {
  margin-top: 16px;
  font-size: 0.9rem;
  color: var(--text-muted);
}

.spinner {
  width: 32px;
  height: 32px;
  margin: 0 auto;
  border: 3px solid var(--surface-muted);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

/* Identity */
.groups-page__identity {
  text-align: right;
  line-height: 1.4;
}

.groups-page__identity span {
  display: block;
  font-size: 0.88rem;
  font-weight: 600;
  color: var(--text-primary);
}

.groups-page__identity small {
  font-size: 0.74rem;
  color: var(--text-muted);
}

/* Layout Header */
.groups-layout-header {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  border-bottom: 2px solid var(--border-default);
  margin-bottom: 28px;
}

/* Toolbar */
.groups-toolbar {
  display: flex;
  gap: 12px;
  margin-bottom: 12px;
}

/* Modern Action Buttons */
.modern-action-btn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 8px 16px;
  border-radius: var(--radius-sm);
  font-size: 0.9rem;
  font-weight: 600;
  border: 1px solid var(--border-default);
  background: var(--surface-white);
  color: var(--text-secondary);
  cursor: pointer;
  transition: all 0.2s ease;
}

.modern-action-btn:hover {
  color: var(--text-primary);
  border-color: var(--text-muted);
  background: var(--surface-subtle);
}

.modern-action-btn--primary {
  background: var(--brand-primary);
  border-color: var(--brand-primary);
  color: #fff;
}

.modern-action-btn--primary:hover {
  background: var(--brand-primary-dark);
  border-color: var(--brand-primary-dark);
  color: #fff;
}

/* Tabs */
.groups-tabs {
  display: flex;
  gap: 4px;
  margin-bottom: -2px;
}

.tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 14px 20px;
  border: none;
  border-bottom: 2px solid transparent;
  margin-bottom: -2px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 0.95rem;
  font-weight: 600;
  font-family: inherit;
  cursor: pointer;
  transition: all 0.2s ease;
}

.tab-btn:hover {
  color: var(--text-primary);
}

.tab-btn.is-active {
  color: var(--brand-primary);
  border-bottom-color: var(--brand-primary);
}

.tab-btn__count {
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 0.72rem;
  font-weight: 700;
  background: var(--surface-muted);
  color: var(--text-secondary);
}

.tab-btn__count--warn {
  background: rgba(245, 158, 11, 0.12);
  color: #d97706;
}

.groups-tab-content {
  min-height: 200px;
}

/* Graph tab */
.graph-tab__bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.graph-tab__label {
  font-size: 0.9rem;
  font-weight: 600;
  color: var(--text-secondary);
}
.graph-tab__state {
  padding: 40px 16px;
  text-align: center;
  color: var(--text-muted);
  font-size: 0.9rem;
}
.graph-tab__state--error {
  color: var(--el-color-danger);
}
.graph-tab__list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.graph-tab__item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  margin-bottom: 8px;
  cursor: pointer;
  transition: all 0.15s ease;
}
.graph-tab__item:hover {
  background: var(--surface-subtle);
  border-color: var(--brand-primary);
}
.graph-tab__meta {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.graph-tab__name {
  font-size: 0.9rem;
  font-weight: 600;
  color: var(--text-primary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 420px;
}
</style>
