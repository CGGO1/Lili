<script setup lang="ts">
import { ref, onMounted, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import LoginModal from '@/components/LoginModal.vue'
import faviconUrl from '@/assets/favicon.ico'

const router = useRouter()
const authStore = useAuthStore()

const showLoginModal = ref(false)

function navigateToApp() {
  if (authStore.isAuthenticated) {
    router.push(authStore.homePath)
  } else {
    showLoginModal.value = true
  }
}

// scroll reveal
onMounted(() => {
  nextTick(() => {
    const reveals = document.querySelectorAll('.scroll-reveal')
    const obs = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          if (entry.isIntersecting) {
            entry.target.classList.add('is-visible')
            obs.unobserve(entry.target)
          }
        })
      },
      { threshold: 0.15 }
    )
    reveals.forEach((el) => obs.observe(el))
  })
})

const features = [
  {
    icon: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none"><path d="M12 2L2 7L12 12L22 7L12 2Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round"/><path d="M2 17L12 22L22 17" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/></svg>`,
    title: '文档知识管理',
    desc: '上传多种格式文档，自动切片、向量化、索引入库，支持断点续传。',
  },
  {
    icon: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none"><circle cx="11" cy="11" r="7" stroke="currentColor" stroke-width="1.5"/><path d="M19 19L16 16" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/></svg>`,
    title: '知识库问答',
    desc: '群组内提问，混合检索（关键词 + 语义向量）驱动 LLM 生成可溯源回答。',
  },
  {
    icon: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none"><circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="1.5"/><path d="M8.5 12C8.5 10.067 10.067 8.5 12 8.5C13.933 8.5 15.5 10.067 15.5 12C15.5 13.933 13.933 15.5 12 15.5C10.067 15.5 8.5 13.933 8.5 12Z" stroke="currentColor" stroke-width="1.5"/></svg>`,
    title: 'AI 智能助手',
    desc: '多轮对话 Agent，支持 SSE 流式输出、工具编排与短期记忆管理。',
  },
  {
    icon: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none"><circle cx="9" cy="6" r="3" stroke="currentColor" stroke-width="1.5"/><circle cx="15" cy="6" r="3" stroke="currentColor" stroke-width="1.5"/><path d="M3 18V17C3 14.7909 4.79086 13 7 13H11C13.2091 13 15 14.7909 15 17V18" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/><path d="M15 13H17C19.2091 13 21 14.7909 21 17V18" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/></svg>`,
    title: '团队协作',
    desc: '创建知识库群组，邀请成员，审批申请，群组间数据隔离。',
  },
  {
    icon: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none"><path d="M8 3H5C3.89543 3 3 3.89543 3 5V8M21 8V5C21 3.89543 20.1046 3 19 3H16M3 16V19C3 20.1046 3.89543 21 5 21H8M16 21H19C20.1046 21 21 20.1046 21 19V16" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/></svg>`,
    title: '答案溯源',
    desc: '每条回答附带引用片段与相关度评分，让 AI 回答有据可查。',
  },
  {
    icon: `<svg width="22" height="22" viewBox="0 0 24 24" fill="none"><rect x="3" y="3" width="18" height="18" rx="4" stroke="currentColor" stroke-width="1.5"/><path d="M12 7V12L15 14" stroke="currentColor" stroke-width="1.5" stroke-linecap="round"/></svg>`,
    title: '安全保障',
    desc: '三级权限体系，JWT + BCrypt 认证，全链路数据加密。',
  },
]

const steps = [
  { num: '01', title: '创建群组，组建团队', desc: '创建知识库群组，通过邀请码或审批机制邀请成员加入协作。' },
  { num: '02', title: '上传文档，自动入库', desc: '上传文档至群组知识库，系统自动完成切片、向量化与索引。' },
  { num: '03', title: '提问检索，获取答案', desc: '在知识库内提问，混合检索驱动 LLM 生成带引用的可信回答。' },
  { num: '04', title: 'AI 助手，持续对话', desc: 'Agent 自主编排工具调用，流式输出，短期记忆管理。' },
]

</script>

<template>
  <div class="landing">
    <!-- ════════ Login Modal ════════ -->
    <LoginModal v-model:visible="showLoginModal" />

    <!-- ════════ Navbar ════════ -->
    <header class="navbar">
      <div class="nav-inner container">
        <a href="/" class="nav-brand">
          <img :src="faviconUrl" alt="Lili Knowledge Base" class="nav-brand__logo" />
          <span>Lili Knowledge Base</span>
        </a>
        <div class="nav-actions">
          <button class="btn-ghost" @click="showLoginModal = true">登录</button>
        </div>
      </div>
    </header>

    <!-- ════════ Hero ════════ -->
    <section class="hero">
      <div class="hero-bg">
        <div class="hero-grid"></div>
        <div class="hero-glow hero-glow-1"></div>
        <div class="hero-glow hero-glow-2"></div>
      </div>
      <div class="hero-content container">
        <div class="hero-badge">
          <span class="badge-pulse"></span>
          RAG + Agent · Lili 智能知识平台
        </div>
        <h1 class="hero-title">
          让每一次提问<br>
          <span class="text-gradient">都有据可查</span>
        </h1>
        <p class="hero-desc">
          基于检索增强生成与 AI Agent 技术，将企业私有知识库与大语言模型深度融合，
          实现精准溯源、自主编排的可信智能知识服务。
        </p>
        <div class="hero-actions">
          <button class="btn-primary" @click="showLoginModal = true">
            开始使用
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none"><path d="M5 12H19M19 12L13 6M19 12L13 18" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/></svg>
          </button>
          <button class="btn-outline" @click="navigateToApp()">
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none"><path d="M8 6L14 12L8 18" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/></svg>
            进入工作台
          </button>
        </div>

        <!-- Metrics -->
        <div class="hero-metrics">
          <div class="metric">
            <span class="metric-value">98<span class="metric-unit">%</span></span>
            <span class="metric-label">检索准确率</span>
          </div>
          <div class="metric-divider"></div>
          <div class="metric">
            <span class="metric-value">&lt;200<span class="metric-unit">ms</span></span>
            <span class="metric-label">平均响应</span>
          </div>
          <div class="metric-divider"></div>
          <div class="metric">
            <span class="metric-value">20<span class="metric-unit">+</span></span>
            <span class="metric-label">文件格式支持</span>
          </div>
        </div>
      </div>
    </section>

    <!-- ════════ Features ════════ -->
    <section class="features" id="features">
      <div class="container">
        <div class="section-header scroll-reveal">
          <span class="section-tag">核心功能</span>
          <h2 class="section-title">覆盖知识管理全链路</h2>
          <p class="section-desc">从文档入库到 AI 对话，一站式构建企业智能知识服务体系</p>
        </div>

        <div class="features-grid">
          <div v-for="(f, i) in features" :key="i" class="feature-card scroll-reveal" :style="{ transitionDelay: `${i * 0.06}s` }">
            <div class="feature-icon" v-html="f.icon"></div>
            <h3>{{ f.title }}</h3>
            <p>{{ f.desc }}</p>
          </div>
        </div>
      </div>
    </section>

    <!-- ════════ Workflow ════════ -->
    <section class="workflow" id="workflow">
      <div class="container container-narrow">
        <div class="section-header scroll-reveal">
          <span class="section-tag">工作流程</span>
          <h2 class="section-title">四步开启智能知识服务</h2>
          <p class="section-desc">从零到一，快速构建企业级 RAG 应用</p>
        </div>

        <div class="steps-list">
          <div v-for="(s, i) in steps" :key="s.num" class="step-row scroll-reveal" :style="{ transitionDelay: `${i * 0.08}s` }">
            <div class="step-num">{{ s.num }}</div>
            <div class="step-divider-v"></div>
            <div class="step-card">
              <h3>{{ s.title }}</h3>
              <p>{{ s.desc }}</p>
            </div>
          </div>
        </div>
      </div>
    </section>

  </div>
</template>


<style scoped>
/* ════════════ Navbar ════════════ */
.navbar {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 100;
  background: rgba(255, 255, 255, 0.92);
  backdrop-filter: blur(16px);
  -webkit-backdrop-filter: blur(16px);
  border-bottom: 1px solid var(--border-default);
}

.nav-inner {
  height: 66px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.nav-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-weight: 700;
  font-size: 17px;
  color: var(--text-primary);
  letter-spacing: -0.01em;
}

.nav-brand__logo {
  width: 28px;
  height: 28px;
  object-fit: contain;
  border-radius: 6px;
}

.nav-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.btn-ghost {
  padding: 7px 18px;
  border-radius: var(--radius-xs);
  font-size: 13.5px;
  font-weight: 500;
  color: var(--text-secondary);
  background: transparent;
  transition: all 0.2s ease;
}

.btn-ghost:hover {
  color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.06);
}

/* ════════════ Hero ════════════ */
.hero {
  position: relative;
  min-height: 100vh;
  display: flex;
  align-items: center;
  background: linear-gradient(180deg, #f0f6fc 0%, #f8fafc 60%, #ffffff 100%);
  overflow: hidden;
  padding: 100px 0 80px;
}

.hero-bg {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.hero-grid {
  position: absolute;
  inset: 0;
  background-image:
    linear-gradient(rgba(74, 144, 217, 0.04) 1px, transparent 1px),
    linear-gradient(90deg, rgba(74, 144, 217, 0.04) 1px, transparent 1px);
  background-size: 56px 56px;
  mask-image: radial-gradient(ellipse 70% 70% at 50% 40%, black 30%, transparent 70%);
}

.hero-glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(120px);
}

.hero-glow-1 {
  width: 500px;
  height: 500px;
  background: rgba(74, 144, 217, 0.12);
  top: -100px;
  right: -150px;
}

.hero-glow-2 {
  width: 350px;
  height: 350px;
  background: rgba(92, 201, 193, 0.1);
  bottom: -80px;
  left: -100px;
}

.hero-content {
  text-align: center;
  position: relative;
  z-index: 2;
  max-width: 720px;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 5px 16px;
  border-radius: 100px;
  background: rgba(74, 144, 217, 0.08);
  border: 1px solid rgba(74, 144, 217, 0.15);
  font-size: 13px;
  font-weight: 500;
  color: var(--brand-primary-dark);
  margin-bottom: 32px;
  animation: fade-in-up 0.5s ease;
}

.badge-pulse {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--brand-accent);
  animation: pulse-ring 2.5s ease-in-out infinite;
}

.hero-title {
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-size: clamp(42px, 6vw, 68px);
  font-weight: 800;
  line-height: 1.12;
  letter-spacing: -0.03em;
  color: var(--text-primary);
  margin-bottom: 20px;
  animation: fade-in-up 0.5s ease 0.1s both;
}

.hero-desc {
  font-size: 16px;
  line-height: 1.7;
  color: var(--text-secondary);
  max-width: 560px;
  margin: 0 auto 40px;
  animation: fade-in-up 0.5s ease 0.2s both;
}

.hero-actions {
  display: flex;
  gap: 14px;
  justify-content: center;
  animation: fade-in-up 0.5s ease 0.3s both;
}

.btn-primary {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 14px 32px;
  border-radius: var(--radius-sm);
  background: var(--brand-primary);
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  transition: all 0.2s ease;
  box-shadow: 0 4px 16px rgba(74, 144, 217, 0.3);
  letter-spacing: 0.01em;
}

.btn-primary:hover {
  background: var(--brand-primary-light);
  box-shadow: 0 6px 24px rgba(74, 144, 217, 0.4);
  transform: translateY(-1px);
}

.btn-outline {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 14px 32px;
  border-radius: var(--radius-sm);
  border: 1.5px solid var(--border-default);
  color: var(--text-secondary);
  font-size: 15px;
  font-weight: 600;
  background: transparent;
  transition: all 0.2s ease;
  letter-spacing: 0.01em;
}

.btn-outline:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  background: rgba(74, 144, 217, 0.04);
}

/* Hero metrics */
.hero-metrics {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 40px;
  margin-top: 80px;
  animation: fade-in-up 0.5s ease 0.4s both;
}

.metric {
  text-align: center;
}

.metric-value {
  display: block;
  font-family: 'Poppins', sans-serif;
  font-size: 32px;
  font-weight: 800;
  color: var(--text-primary);
  line-height: 1;
  margin-bottom: 6px;
}

.metric-unit {
  font-size: 18px;
  color: var(--brand-accent-dark);
}

.metric-label {
  font-size: 12.5px;
  color: var(--text-muted);
  font-weight: 500;
  letter-spacing: 0.02em;
}

.metric-divider {
  width: 1px;
  height: 36px;
  background: var(--border-default);
}

/* ════════════ Section Headers ════════════ */
.section-header {
  text-align: center;
  margin-bottom: 64px;
}

.section-tag {
  display: inline-block;
  padding: 4px 14px;
  border-radius: 100px;
  background: rgba(74, 144, 217, 0.08);
  color: var(--brand-primary-dark);
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.03em;
  margin-bottom: 16px;
}

.section-title {
  font-family: 'Poppins', 'Noto Sans SC', sans-serif;
  font-size: clamp(26px, 3.5vw, 38px);
  font-weight: 800;
  color: var(--text-primary);
  letter-spacing: -0.02em;
  margin-bottom: 12px;
}

.section-desc {
  font-size: 15px;
  color: var(--text-secondary);
  max-width: 440px;
  margin: 0 auto;
}

/* ════════════ Features ════════════ */
.features {
  padding: 120px 0;
  background: var(--surface-white);
}

.features-grid {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 20px;
}

.feature-card {
  padding: 36px 30px;
  border-radius: var(--radius-md);
  border: 1px solid var(--border-subtle);
  background: var(--surface-white);
  transition: all var(--ease-in-out);
  cursor: pointer;
}

.feature-card:hover {
  border-color: rgba(74, 144, 217, 0.15);
  box-shadow: var(--shadow-lg);
  transform: translateY(-2px);
}

.feature-icon {
  width: 42px;
  height: 42px;
  border-radius: 10px;
  background: var(--surface-accent);
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--brand-primary);
  margin-bottom: 20px;
  transition: all var(--ease-in-out);
}

.feature-card:hover .feature-icon {
  background: var(--brand-primary);
  color: #fff;
}

.feature-card h3 {
  font-size: 16px;
  font-weight: 700;
  color: var(--text-primary);
  margin-bottom: 8px;
}

.feature-card p {
  font-size: 13.5px;
  color: var(--text-secondary);
  line-height: 1.65;
  margin: 0;
}

/* ════════════ Workflow ════════════ */
.workflow {
  padding: 120px 0;
  background: var(--surface-subtle);
}

.steps-list {
  display: flex;
  flex-direction: column;
  gap: 0;
}

.step-row {
  display: flex;
  gap: 28px;
  align-items: stretch;
}

.step-num {
  width: 52px;
  height: 52px;
  border-radius: 14px;
  background: linear-gradient(135deg, rgba(74, 144, 217, 0.1), rgba(92, 201, 193, 0.08));
  display: flex;
  align-items: center;
  justify-content: center;
  font-family: 'Poppins', sans-serif;
  font-size: 20px;
  font-weight: 800;
  color: var(--brand-primary);
  flex-shrink: 0;
}

.step-divider-v {
  width: 2px;
  background: linear-gradient(to bottom, var(--brand-primary), var(--brand-accent));
  border-radius: 1px;
  flex-shrink: 0;
  opacity: 0.2;
  margin: 4px 0;
}

.step-row:last-child .step-divider-v {
  opacity: 0;
}

.step-card {
  flex: 1;
  padding: 18px 0 36px;
}

.step-card h3 {
  font-size: 18px;
  font-weight: 700;
  color: var(--text-primary);
  margin-bottom: 6px;
}

.step-card p {
  font-size: 14px;
  color: var(--text-secondary);
  line-height: 1.6;
  margin: 0;
}

/* ════════════ Responsive ════════════ */
@media (max-width: 1024px) {
  .features-grid { grid-template-columns: repeat(2, 1fr); }
}

@media (max-width: 768px) {
  .nav-links { display: none; }
  .hero { padding: 140px 0 60px; }
  .hero-title { font-size: 36px; }
  .hero-actions { flex-direction: column; align-items: center; }
  .hero-metrics { gap: 24px; }
  .metric-value { font-size: 26px; }
  .features-grid { grid-template-columns: 1fr; }
}
</style>
