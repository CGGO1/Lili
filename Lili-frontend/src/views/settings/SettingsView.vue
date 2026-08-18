<script setup lang="ts">
import { reactive, ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { extractApiError } from '@/api/http'
import {
  fetchCurrentUser,
  updateProfile,
  uploadAvatar,
  type UpdateProfilePayload,
} from '@/api/auth'

const router = useRouter()
const authStore = useAuthStore()

const mustChange = computed(() => authStore.currentUser?.mustChangePassword ?? false)

// ── 个人资料表单 ──
const profileForm = reactive<UpdateProfilePayload>({
  displayName: '',
  avatar: '',
  email: '',
  phone: '',
  bio: '',
})
const avatarFileInput = ref<HTMLInputElement | null>(null)
const avatarPreview = ref<string | null>(null)
const profileLoading = ref(false)
const profileSuccess = ref('')
const profileError = ref('')

// ── 密码表单 ──
const pwdForm = reactive({
  currentPassword: '',
  newPassword: '',
  confirmPassword: '',
})
const pwdLoading = ref(false)
const pwdSuccess = ref('')
const pwdError = ref('')

function syncProfileFromStore() {
  const user = authStore.currentUser
  if (!user) return
  profileForm.displayName = user.displayName ?? ''
  profileForm.avatar = user.avatar ?? ''
  profileForm.email = user.email ?? ''
  profileForm.phone = user.phone ?? ''
  profileForm.bio = user.bio ?? ''
  avatarPreview.value = user.avatar
}

onMounted(() => {
  syncProfileFromStore()
})

function getInitial(name: string): string {
  return name?.charAt(0).toUpperCase() ?? '?'
}

function onAvatarClick() {
  avatarFileInput.value?.click()
}

async function onAvatarChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return

  // 本地预览
  const reader = new FileReader()
  reader.onload = () => {
    avatarPreview.value = reader.result as string
  }
  reader.readAsDataURL(file)

  profileError.value = ''
  profileSuccess.value = ''
  try {
    profileLoading.value = true
    const url = await uploadAvatar(file)
    profileForm.avatar = url
    avatarPreview.value = url
    profileSuccess.value = '头像上传成功，请保存个人资料'
  } catch (err) {
    profileError.value = extractApiError(err, '上传头像失败')
  } finally {
    profileLoading.value = false
    if (target) target.value = ''
  }
}

async function handleUpdateProfile() {
  profileError.value = ''
  profileSuccess.value = ''

  if (!profileForm.displayName?.trim()) {
    profileError.value = '昵称不能为空'
    return
  }

  profileLoading.value = true
  try {
    await updateProfile({
      displayName: profileForm.displayName.trim(),
      avatar: profileForm.avatar?.trim() || undefined,
      email: profileForm.email?.trim() || undefined,
      phone: profileForm.phone?.trim() || undefined,
      bio: profileForm.bio?.trim() || undefined,
    })
    // 刷新当前用户信息
    authStore.currentUser = await fetchCurrentUser()
    syncProfileFromStore()
    profileSuccess.value = '个人资料已保存'
  } catch (err) {
    profileError.value = extractApiError(err, '保存个人资料失败')
  } finally {
    profileLoading.value = false
  }
}

async function handleChangePassword() {
  pwdError.value = ''
  pwdSuccess.value = ''

  if (!pwdForm.currentPassword.trim() || !pwdForm.newPassword.trim() || !pwdForm.confirmPassword.trim()) {
    pwdError.value = '请填写所有密码字段'
    return
  }

  if (pwdForm.newPassword.length < 6) {
    pwdError.value = '新密码长度至少 6 个字符'
    return
  }

  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    pwdError.value = '两次输入的新密码不一致'
    return
  }

  if (pwdForm.currentPassword === pwdForm.newPassword) {
    pwdError.value = '新密码不能与当前密码相同'
    return
  }

  pwdLoading.value = true
  try {
    await authStore.changePassword({
      currentPassword: pwdForm.currentPassword,
      newPassword: pwdForm.newPassword,
    })
    pwdForm.currentPassword = ''
    pwdForm.newPassword = ''
    pwdForm.confirmPassword = ''
    pwdSuccess.value = '密码修改成功'

    if (mustChange.value) {
      setTimeout(() => {
        router.push(authStore.homePath)
      }, 1200)
    }
  } catch (err) {
    pwdError.value = extractApiError(err, '修改密码失败')
  } finally {
    pwdLoading.value = false
  }
}
</script>

<template>
  <div class="settings-page">
    <div class="page-header">
      <h1>系统设置</h1>
      <p>账号安全与密码管理</p>
    </div>

    <!-- 强制修改密码提示 -->
    <div v-if="mustChange" class="must-change-banner">
      <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
        <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="1.5"/>
        <path d="M12 8V12" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/>
        <circle cx="12" cy="16" r="0.5" fill="currentColor" stroke="none"/>
      </svg>
      <span>出于安全考虑，您需要先修改密码后才能继续使用系统</span>
    </div>

    <!-- 双栏布局 -->
    <div class="settings-grid">
      <!-- 个人资料 -->
      <div class="settings-card">
        <h2 class="card-title">个人资料</h2>
        <form class="profile-form" @submit.prevent="handleUpdateProfile">
          <div class="avatar-row">
            <div class="avatar-preview" @click="onAvatarClick">
              <img v-if="avatarPreview" :src="avatarPreview" alt="头像" />
              <span v-else>{{ getInitial(profileForm.displayName || authStore.currentUser?.displayName || '') }}</span>
              <div class="avatar-overlay">
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                  <path d="M12 5v14M5 12h14" stroke-linecap="round"/>
                </svg>
              </div>
            </div>
            <input
              ref="avatarFileInput"
              type="file"
              accept="image/jpeg,image/png,image/gif,image/webp"
              class="avatar-input"
              @change="onAvatarChange"
            />
            <div class="avatar-hint">
              <p>点击更换头像</p>
              <span>支持 JPG / PNG / GIF / WebP，最大 2MB</span>
            </div>
          </div>

          <div class="form-row">
            <div class="input-group">
              <label>昵称</label>
              <input v-model="profileForm.displayName" placeholder="请输入昵称" maxlength="128" />
            </div>
            <div class="input-group">
              <label>手机号</label>
              <input v-model="profileForm.phone" placeholder="请输入手机号" maxlength="32" />
            </div>
          </div>
          <div class="form-row">
            <div class="input-group">
              <label>邮箱</label>
              <input v-model="profileForm.email" type="email" placeholder="请输入邮箱" maxlength="128" />
            </div>
          </div>
          <div class="input-group">
            <label>个人简介</label>
            <textarea v-model="profileForm.bio" placeholder="写点什么介绍一下自己..." maxlength="512" rows="2" />
          </div>

          <p v-if="profileError" class="form-error">{{ profileError }}</p>
          <p v-if="profileSuccess" class="form-success">{{ profileSuccess }}</p>

          <button type="submit" class="btn-submit" :disabled="profileLoading">
            <span v-if="!profileLoading">保存个人资料</span>
            <span v-else>保存中...</span>
          </button>
        </form>
      </div>

      <!-- 修改密码 -->
      <div class="settings-card">
        <h2 class="card-title">修改密码</h2>
        <form class="password-form" @submit.prevent="handleChangePassword">
          <div class="input-group">
            <label>当前密码</label>
            <input
              v-model="pwdForm.currentPassword"
              type="password"
              placeholder="输入当前密码"
              autocomplete="current-password"
            />
          </div>
          <div class="input-group">
            <label>新密码</label>
            <input
              v-model="pwdForm.newPassword"
              type="password"
              placeholder="输入新密码（至少 6 位）"
              autocomplete="new-password"
            />
          </div>
          <div class="input-group">
            <label>确认新密码</label>
            <input
              v-model="pwdForm.confirmPassword"
              type="password"
              placeholder="再次输入新密码"
              autocomplete="new-password"
            />
          </div>

          <p v-if="pwdError" class="form-error">{{ pwdError }}</p>
          <p v-if="pwdSuccess" class="form-success">{{ pwdSuccess }}</p>

          <button type="submit" class="btn-submit" :disabled="pwdLoading">
            <span v-if="!pwdLoading">保存修改</span>
            <span v-else>保存中...</span>
          </button>
        </form>
      </div>
    </div>
  </div>
</template>

<style scoped>
.settings-page {
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.page-header {
  margin-bottom: 20px;
  flex-shrink: 0;
}
.page-header h1 {
  font-size: 22px;
  font-weight: 800;
  color: var(--text-primary);
  margin-bottom: 2px;
}
.page-header p {
  font-size: 13px;
  color: var(--text-secondary);
  margin: 0;
}

/* ── 强制修改密码横幅 ── */
.must-change-banner {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  background: linear-gradient(135deg, rgba(245, 158, 11, 0.08), rgba(245, 158, 11, 0.03));
  border: 1px solid rgba(245, 158, 11, 0.2);
  border-radius: var(--radius-sm);
  color: #b45309;
  font-size: 13px;
  font-weight: 500;
  margin-bottom: 18px;
  flex-shrink: 0;
}
.must-change-banner svg {
  flex-shrink: 0;
  color: #f59e0b;
}

/* ── 双栏网格 ── */
.settings-grid {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
  gap: 24px;
  flex: 1;
  min-height: 0;
  align-items: start;
}

/* ── 设置卡片 ── */
.settings-card {
  background: var(--surface-white);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  padding: 22px 26px;
}

.card-title {
  font-size: 15px;
  font-weight: 700;
  color: var(--text-primary);
  margin-bottom: 18px;
}

/* ── 表单 ── */
.profile-form,
.password-form {
  display: flex;
  flex-direction: column;
  gap: 13px;
}

/* ── 双列表单行（昵称+手机号） ── */
.form-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

/* ── 头像上传 ── */
.avatar-row {
  display: flex;
  align-items: center;
  gap: 14px;
}

.avatar-preview {
  position: relative;
  width: 64px;
  height: 64px;
  border-radius: 50%;
  background: linear-gradient(135deg, var(--brand-primary), var(--brand-accent));
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 22px;
  font-weight: 700;
  cursor: pointer;
  overflow: hidden;
  flex-shrink: 0;
}

.avatar-preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.avatar-overlay {
  position: absolute;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  opacity: 0;
  transition: opacity 0.2s ease;
}

.avatar-preview:hover .avatar-overlay {
  opacity: 1;
}

.avatar-input {
  position: absolute;
  opacity: 0;
  width: 0;
  height: 0;
}

.avatar-hint p {
  margin: 0 0 2px;
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.avatar-hint span {
  font-size: 11.5px;
  color: var(--text-muted);
}

.input-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.input-group label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-primary);
}

.input-group input {
  padding: 8px 11px;
  border: 1.5px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: 13.5px;
  font-family: inherit;
  color: var(--text-primary);
  background: var(--surface-white);
  transition: border-color 0.2s ease, box-shadow 0.2s ease;
  outline: none;
}

.input-group input::placeholder,
.input-group textarea::placeholder {
  color: #94a3b8;
}

.input-group input:focus,
.input-group textarea:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(74, 144, 217, 0.1);
}

.input-group textarea {
  padding: 8px 11px;
  border: 1.5px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: 13.5px;
  font-family: inherit;
  color: var(--text-primary);
  background: var(--surface-white);
  resize: vertical;
  outline: none;
}

.form-error {
  font-size: 12.5px;
  color: var(--el-color-danger);
  margin: 0;
}

.form-success {
  font-size: 12.5px;
  color: var(--el-color-success);
  margin: 0;
}

.btn-submit {
  padding: 9px 20px;
  border-radius: var(--radius-sm);
  background: linear-gradient(135deg, var(--brand-primary), var(--brand-primary-dark));
  color: #fff;
  font-size: 13.5px;
  font-weight: 600;
  transition: all 0.2s ease;
  box-shadow: 0 4px 14px rgba(74, 144, 217, 0.25);
  margin-top: 2px;
}

.btn-submit:hover:not(:disabled) {
  box-shadow: 0 6px 20px rgba(74, 144, 217, 0.35);
  transform: translateY(-1px);
}

.btn-submit:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
</style>
