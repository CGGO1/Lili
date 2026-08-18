<script setup lang="ts">
import type { GroupItem } from '@/api/group'
import GroupCard from './GroupCard.vue'
import EmptyState from '@/components/EmptyState.vue'

defineProps<{
  items: GroupItem[]
  leavingIds: Set<number>
}>()

const emit = defineEmits<{
  view: [groupId: number]
  leave: [groupId: number]
}>()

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
      title="你还没有加入任何小组"
      description="接受其他用户的邀请，或点击上方「加入小组」输入组织 ID 提交加入申请。"
    />

    <div v-else class="tab-card-grid">
      <GroupCard
        v-for="group in items"
        :key="group.groupId"
        :title="group.groupName"
        :description="group.description"
        :code="group.groupCode"
        :time="`创建于 ${formatDate(group.createdAt)}`"
        :tagText="group.isPublic ? '公共' : group.role === 'ADMIN' ? '管理员' : '成员'"
        :tagType="group.isPublic ? 'accent' : group.role === 'ADMIN' ? 'warning' : 'success'"
        @click="emit('view', group.groupId)"
      >
        <template #meta v-if="group.pendingRequestCount && group.pendingRequestCount > 0">
          <div class="group-card__alert">
            <span class="alert-dot"></span>
            <span>有 {{ group.pendingRequestCount }} 条加入申请待处理</span>
          </div>
        </template>
        <template v-if="!group.isPublic" #actions>
          <button
            class="minimal-action-btn minimal-action-btn--danger"
            type="button"
            :disabled="leavingIds.has(group.groupId)"
            @click.stop="emit('leave', group.groupId)"
          >
            {{ leavingIds.has(group.groupId) ? '退出中...' : '退出小组' }}
          </button>
        </template>
      </GroupCard>
    </div>
  </div>
</template>

<style scoped>
.tab-card-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: 24px;
}


.minimal-action-btn {
  background: none;
  border: none;
  padding: 0;
  font-size: 0.85rem;
  font-weight: 600;
  cursor: pointer;
  color: var(--text-secondary);
  transition: color 0.2s;
}

.minimal-action-btn:hover {
  color: var(--brand-primary);
}

.minimal-action-btn--danger:hover {
  color: var(--el-color-danger);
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


.minimal-action-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

</style>
