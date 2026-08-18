import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    // ── 公开页面（无侧边栏布局） ──
    {
      path: '/',
      name: 'home',
      component: () => import('../views/HomeView.vue'),
      meta: { title: 'Lili Knowledge Base' },
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { title: '登录 - Lili Knowledge Base' },
    },

    // ── 认证后的工作区（含侧边栏布局） ──
    {
      path: '/app',
      component: () => import('../layouts/DefaultLayout.vue'),
      redirect: '/app/groups',
      children: [
        {
          path: 'documents',
          name: 'documents',
          component: () => import('../views/documents/DocumentListView.vue'),
          meta: { title: '文档管理' },
        },
        {
          path: 'qa',
          name: 'qa',
          component: () => import('../views/qa/QaView.vue'),
          meta: { title: '知识库问答' },
        },
        {
          path: 'assistant',
          name: 'assistant',
          component: () => import('../views/assistant/AssistantView.vue'),
          meta: { title: 'AI 助手' },
        },
        {
          path: 'assistant/:sessionId',
          name: 'assistant-chat',
          component: () => import('../views/assistant/AssistantView.vue'),
          meta: { title: 'AI 助手' },
        },
        {
          path: 'assistant-memory',
          name: 'assistant-memory',
          component: () => import('../views/assistant/AssistantMemoryView.vue'),
          meta: { title: '长期记忆' },
        },
        {
          path: 'ocr',
          name: 'ocr',
          component: () => import('../views/ocr/OcrRecognizeView.vue'),
          meta: { title: 'OCR识别' },
        },
        {
          path: 'ocr/tasks',
          name: 'ocr-tasks',
          component: () => import('../views/ocr/OcrTaskListView.vue'),
          meta: { title: '识别历史' },
        },
        {
          path: 'ocr/tasks/:id',
          name: 'ocr-task-detail',
          component: () => import('../views/ocr/OcrTaskDetailView.vue'),
          meta: { title: '识别任务详情' },
        },
        {
          path: 'groups',
          name: 'groups',
          component: () => import('../views/groups/GroupsPage.vue'),
          meta: { title: '协作小组' },
        },
        {
          path: 'chatroom',
          name: 'chatroom',
          component: () => import('../views/chatroom/ChatRoomView.vue'),
          meta: { title: '聊天室' },
        },
        {
          path: 'admin/users',
          name: 'admin-users',
          component: () => import('../views/admin/UserManagementView.vue'),
          meta: { title: '用户管理', requireAdmin: true },
        },
        {
          path: 'admin/metrics',
          name: 'admin-metrics',
          component: () => import('../views/admin/MetricsView.vue'),
          meta: { title: '使用统计', requireAdmin: true },
        },
        {
          path: 'admin/monitor/infrastructure',
          name: 'admin-monitor-infra',
          component: () => import('../views/admin/MonitorInfrastructureView.vue'),
          meta: { title: '中间件监控', requireAdmin: true },
        },
        {
          path: 'admin/monitor/vector',
          name: 'admin-monitor-vector',
          component: () => import('../views/admin/MonitorVectorView.vue'),
          meta: { title: '向量监控', requireAdmin: true },
        },
        {
          path: 'admin/monitor/agent',
          name: 'admin-monitor-agent',
          component: () => import('../views/admin/MonitorAgentView.vue'),
          meta: { title: 'Agent 监控', requireAdmin: true },
        },
        {
          path: 'admin/monitor/match',
          name: 'admin-monitor-match',
          component: () => import('../views/admin/MonitorMatchView.vue'),
          meta: { title: '匹配度监控', requireAdmin: true },
        },
        {
          path: 'graph',
          name: 'graph',
          component: () => import('../views/graph/GraphView.vue'),
          meta: { title: '知识图谱' },
        },
        {
          path: 'settings',
          name: 'settings',
          component: () => import('../views/settings/SettingsView.vue'),
          meta: { title: '系统设置' },
        },
      ],
    },

    // ── 404 ──
    {
      path: '/:pathMatch(.*)*',
      name: 'not-found',
      component: () => import('../views/NotFoundView.vue'),
      meta: { title: '页面未找到' },
    },
  ],
  scrollBehavior() {
    return { top: 0 }
  },
})

// 全局标题守卫
router.afterEach((to) => {
  document.title = (to.meta.title as string) || 'Lili Knowledge Base'
})

// 全局认证守卫
router.beforeEach(async (to, _from, next) => {
  const authStore = useAuthStore()
  const isPublic = to.path === '/' || to.path === '/login' || to.name === 'not-found'

  // 尝试恢复会话（内部有去重，不会重复请求）
  await authStore.bootstrap()

  // 已登录用户访问公开页面 → 跳转到工作区首页
  if (authStore.isAuthenticated && isPublic) {
    return next(authStore.homePath)
  }

  // 未登录用户访问受保护页面 → 跳转到登录页
  if (!authStore.isAuthenticated && !isPublic) {
    return next('/login')
  }

  // 角色/权限检查
  if (authStore.isAuthenticated && !isPublic) {
    const redirect = authStore.resolveRedirectForPath(to.path)
    if (redirect) {
      return next(redirect)
    }
  }

  next()
})

export default router
