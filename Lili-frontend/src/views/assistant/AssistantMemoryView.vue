<script setup lang="ts">
import { ref, onMounted, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  fetchAssistantMemories,
  deleteAssistantMemory,
  fetchAssistantGroupMemories,
  deleteAssistantGroupMemory,
  type AssistantUserMemoryItem,
  type AssistantGroupMemoryItem,
} from '@/api/assistant-memory'
import { fetchGroups, type GroupItem } from '@/api/group'

// ── 我的记忆（分页） ──
const mineLoading = ref(false)
const mineItems = ref<AssistantUserMemoryItem[]>([])
const mineTotal = ref(0)
const minePage = ref(1)
const minePageSize = ref(50)

// ── 群组沉淀知识 ──
const groupTab = ref(false)
const groupLoading = ref(false)
const groupList = ref<GroupItem[]>([])
const selectedGroupId = ref<number | null>(null)
const groupItems = ref<AssistantGroupMemoryItem[]>([])

/** 类别展示配置 */
const categoryMeta: Record<string, { label: string; type: 'primary' | 'success' | 'warning' | 'info' }> = {
  FACT: { label: '事实', type: 'primary' },
  PREFERENCE: { label: '偏好', type: 'success' },
  CONSTRAINT: { label: '约束', type: 'warning' },
  WORK_CONTEXT: { label: '工作背景', type: 'info' },
}

function categoryLabel(category: string): string {
  return categoryMeta[category]?.label ?? category
}

function categoryType(category: string): 'primary' | 'success' | 'warning' | 'info' {
  return categoryMeta[category]?.type ?? 'info'
}

function formatConfidence(confidence: number | null): string {
  if (confidence == null) return '-'
  return `${Math.round(confidence * 100)}%`
}

function formatTime(value: string | null): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '-'
  return date.toLocaleString('zh-CN', { hour12: false })
}

async function loadMineMemories() {
  mineLoading.value = true
  try {
    const page = await fetchAssistantMemories(minePage.value, minePageSize.value)
    mineItems.value = page.items
    mineTotal.value = page.total
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载长期记忆失败')
  } finally {
    mineLoading.value = false
  }
}

async function handleDelete(item: AssistantUserMemoryItem) {
  try {
    await deleteAssistantMemory(item.id)
    ElMessage.success('已删除该条记忆')
    // 若当前页删空且非第一页，回退一页
    if (mineItems.value.length === 1 && minePage.value > 1) {
      minePage.value -= 1
    }
    await loadMineMemories()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '删除记忆失败')
  }
}

// ── 群组记忆 ──
async function loadGroups() {
  try {
    const result = await fetchGroups()
    groupList.value = [...result.ownedGroups, ...result.joinedGroups]
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载群组列表失败')
  }
}

function canManageGroup(group: GroupItem): boolean {
  return group.role === 'OWNER'
}

async function loadGroupMemories() {
  if (selectedGroupId.value == null) {
    groupItems.value = []
    return
  }
  groupLoading.value = true
  try {
    groupItems.value = await fetchAssistantGroupMemories(selectedGroupId.value)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '加载群组记忆失败')
  } finally {
    groupLoading.value = false
  }
}

async function handleGroupDelete(item: AssistantGroupMemoryItem) {
  try {
    await deleteAssistantGroupMemory(item.id)
    ElMessage.success('已删除该条群组记忆')
    await loadGroupMemories()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '删除群组记忆失败')
  }
}

watch(selectedGroupId, loadGroupMemories)
watch(groupTab, (visible) => {
  if (visible && groupList.value.length === 0) {
    loadGroups()
  }
})

function onPageChange() {
  loadMineMemories()
}

onMounted(loadMineMemories)
</script>

<template>
  <div class="memory-view">
    <el-card shadow="never">
      <template #header>
        <div class="memory-view__header">
          <div>
            <span class="memory-view__title">长期记忆</span>
            <span class="memory-view__subtitle">
              助手从你的对话中沉淀的稳定事实、偏好与约束，会在后续所有会话中自动运用。
            </span>
          </div>
          <el-button :loading="mineLoading" @click="loadMineMemories">刷新</el-button>
        </div>
      </template>

      <el-tabs v-model="groupTab" type="card">
        <!-- ── 我的记忆 ── -->
        <el-tab-pane label="我的记忆" :name="false">
          <el-table
            v-loading="mineLoading"
            :data="mineItems"
            empty-text="暂无长期记忆，多与助手对话后会自动沉淀"
          >
            <el-table-column label="类别" width="110">
              <template #default="{ row }">
                <el-tag :type="categoryType(row.category)" size="small">{{ categoryLabel(row.category) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="内容" prop="content" min-width="280" show-overflow-tooltip />
            <el-table-column label="置信度" width="90">
              <template #default="{ row }">{{ formatConfidence(row.confidence) }}</template>
            </el-table-column>
            <el-table-column label="版本" width="80" prop="version" />
            <el-table-column label="最近确认" width="170">
              <template #default="{ row }">{{ formatTime(row.lastReinforcedAt) }}</template>
            </el-table-column>
            <el-table-column label="沉淀时间" width="170">
              <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="90" align="center">
              <template #default="{ row }">
                <el-popconfirm
                  title="确定删除该条记忆？"
                  confirm-button-text="删除"
                  cancel-button-text="取消"
                  @confirm="handleDelete(row)"
                >
                  <template #reference>
                    <el-button type="danger" link size="small">删除</el-button>
                  </template>
                </el-popconfirm>
              </template>
            </el-table-column>
          </el-table>
          <div class="memory-view__pagination">
            <el-pagination
              v-model:current-page="minePage"
              v-model:page-size="minePageSize"
              layout="total, prev, pager, next"
              :total="mineTotal"
              :page-size-options="[50, 100, 200]"
              @current-change="onPageChange"
            />
          </div>
        </el-tab-pane>

        <!-- ── 群组沉淀知识 ── -->
        <el-tab-pane label="群组沉淀知识" :name="true">
          <div class="memory-view__group-select">
            <span class="memory-view__group-label">选择群组：</span>
            <el-select
              v-model="selectedGroupId"
              placeholder="选择群组查看沉淀知识"
              clearable
              style="width: 320px"
              :loading="groupLoading"
            >
              <el-option
                v-for="group in groupList"
                :key="group.groupId"
                :label="group.groupName"
                :value="group.groupId"
              >
                <span>{{ group.groupName }}</span>
                <el-tag v-if="canManageGroup(group)" size="small" type="warning" class="memory-view__group-owner">
                  OWNER
                </el-tag>
              </el-option>
            </el-select>
          </div>

          <el-table v-loading="groupLoading" :data="groupItems" empty-text="该群组暂无沉淀知识">
            <el-table-column label="类别" width="110">
              <template #default="{ row }">
                <el-tag :type="categoryType(row.category)" size="small">{{ categoryLabel(row.category) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="内容" prop="content" min-width="280" show-overflow-tooltip />
            <el-table-column label="置信度" width="90">
              <template #default="{ row }">{{ formatConfidence(row.confidence) }}</template>
            </el-table-column>
            <el-table-column label="最近确认" width="170">
              <template #default="{ row }">{{ formatTime(row.lastReinforcedAt) }}</template>
            </el-table-column>
            <el-table-column label="沉淀时间" width="170">
              <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="90" align="center">
              <template #default="{ row }">
                <el-popconfirm
                  v-if="canManageGroup(groupList.find((g) => g.groupId === selectedGroupId)!)"
                  title="确定删除该条群组记忆？"
                  confirm-button-text="删除"
                  cancel-button-text="取消"
                  @confirm="handleGroupDelete(row)"
                >
                  <template #reference>
                    <el-button type="danger" link size="small">删除</el-button>
                  </template>
                </el-popconfirm>
                <span v-else class="memory-view__no-perm">仅群主可删</span>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<style scoped>
.memory-view__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.memory-view__title {
  font-size: 16px;
  font-weight: 600;
}

.memory-view__subtitle {
  margin-left: 12px;
  font-size: 13px;
  color: #909399;
}

.memory-view__pagination {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.memory-view__group-select {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
}

.memory-view__group-label {
  font-size: 14px;
  color: #606266;
}

.memory-view__group-owner {
  margin-left: 8px;
}

.memory-view__no-perm {
  font-size: 12px;
  color: #c0c4cc;
}
</style>
