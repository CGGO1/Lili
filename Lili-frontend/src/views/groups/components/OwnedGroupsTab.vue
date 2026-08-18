<script setup lang="ts">
import type { GroupItem } from '@/api/group'
import GroupCard from './GroupCard.vue'
import EmptyState from '@/components/EmptyState.vue'

defineProps<{
  items: GroupItem[]
}>()

const emit = defineEmits<{
  manage: [groupId: number]
  delete: [groupId: number]
}>()

/** 仅当群组内只有群主本人、且没有任何文档时才允许删除 */
function canDelete(group: GroupItem): boolean {
  return !group.isPublic && (group.memberCount ?? 0) === 1 && (group.documentCount ?? 0) === 0
}

function formatDate(dateStr?: string) {
  if (!dateStr) return '未知时间'
  const d = new Date(dateStr)
  if (!isNaN(d.getTime())) {
    return `${d.getFullYear()}.${String(d.getMonth() + 1).padStart(2, '0')}.${String(d.getDate()).padStart(2, '0')}`
  }
  const parts = String(dateStr).split(' ')
  const datePart = parts[0]?.split('T')[0] ?? ''
  return datePart.replace(/-/g, '.')
}
</script>

<template>
  <div>
    <EmptyState
      v-if="items.length === 0"
      title="你还没有创建任何小组"
      description="点击上方「创建小组」创建你的第一个协作空间，创建后即可邀请成员、上传文档。"
    />

    <div v-else class="tab-card-grid">
      <GroupCard
        v-for="group in items"
        :key="group.groupId"
        :title="group.groupName"
        :description="group.description"
        :code="group.groupCode"
        :time="`创建于 ${formatDate(group.createdAt)}`"
        :tagText="group.isPublic ? '公共' : '所有者'"
        tagType="accent"
        @click="emit('manage', group.groupId)"
      >
        <template #meta v-if="group.pendingRequestCount && group.pendingRequestCount > 0">
          <div class="group-card__alert">
            <span class="alert-dot"></span>
            <span>有 {{ group.pendingRequestCount }} 条加入申请待处理</span>
          </div>
        </template>

        <template #actions>
          <button
            v-if="canDelete(group)"
            class="group-card__delete"
            type="button"
            title="删除小组（仅当群组只有你本人且无文档时可用）"
            @click.stop="emit('delete', group.groupId)"
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
              <path stroke-linecap="round" stroke-linejoin="round" d="M3 6h18M8 6V4a1 1 0 011-1h6a1 1 0 011 1v2m2 0v14a1 1 0 01-1 1H7a1 1 0 01-1-1V6h12z" />
            </svg>
            删除
          </button>
        </template>
      </GroupCard>
    </div>
  </div>
</template>

<style scoped>
/* Reuses styles from InvitationsTab — see that file for full style definitions */
.tab-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: 24px;
}

.group-card__delete {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 12px;
  border-radius: var(--radius-sm);
  font-size: 0.8rem;
  font-weight: 600;
  border: 1px solid rgba(239, 68, 68, 0.3);
  background: rgba(239, 68, 68, 0.08);
  color: var(--el-color-danger);
  cursor: pointer;
  transition: all 0.2s ease;
}

.group-card__delete:hover {
  background: var(--el-color-danger);
  border-color: var(--el-color-danger);
  color: #fff;
}

.group-card__alert {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-top: 12px;
  padding: 6px 10px;
  border-radius: var(--radius-sm);
  background: rgba(239, 68, 68, 0.08);
  color: var(--el-color-danger);
  font-size: 0.82rem;
  font-weight: 600;
}

.alert-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--el-color-danger);
  animation: pulse-ring 2s infinite;
}

@keyframes pulse-ring {
  0% { box-shadow: 0 0 0 0 rgba(239, 68, 68, 0.4); }
  70% { box-shadow: 0 0 0 4px rgba(239, 68, 68, 0); }
  100% { box-shadow: 0 0 0 0 rgba(239, 68, 68, 0); }
}
</style>
