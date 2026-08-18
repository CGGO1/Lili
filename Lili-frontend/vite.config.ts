import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// https://vite.dev/config/
const apiProxyTarget = process.env.VITE_DEV_PROXY_TARGET ?? 'http://localhost:10000'

export default defineConfig({
  plugins: [vue()],
  build: {
    rollupOptions: {
      output: {
        // 按厂商分包：ECharts/Element Plus/Vue 等大依赖独立 chunk，
        // 利用浏览器缓存减少重复下载，并降低首屏主包体积
        manualChunks(id) {
          if (!id.includes('node_modules')) return undefined
          if (id.includes('echarts') || id.includes('zrender')) return 'echarts'
          if (id.includes('element-plus') || id.includes('@element-plus')
            || id.includes('@popperjs') || id.includes('@floating-ui')) return 'element-plus'
          if (id.includes('vue') || id.includes('pinia') || id.includes('vue-router')) return 'vue-vendor'
          if (id.includes('marked') || id.includes('highlight.js')) return 'markdown'
          if (id.includes('xlsx')) return 'xlsx'
          return 'vendor'
        },
      },
    },
  },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  server: {
    // 监听所有网卡，允许通过本机 IP 访问（而不只是 localhost）
    host: '0.0.0.0',
    // 固定开发端口，避免 IP 访问时出现端口漂移
    port: 5173,
    // 允许任何 Host 头访问（用局域网/公网 IP 直接访问时不再被 Vite 拦截到 403）
    allowedHosts: true,
    proxy: {
      // 所有 /api/** 统一走 Java 网关（含 PDF 检查器）
      '/api': {
        target: apiProxyTarget,
        changeOrigin: true,
        // SSE 关键：禁用代理缓冲；Vite 底层 http-proxy 默认会缓冲响应流，
        // 会导致 text/event-stream 里的 delta 堆到最后才一并送达浏览器，
        // 从而破坏打字机效果。设置为 false 后 http-proxy 直接把字节透传。
        selfHandleResponse: false,
        ws: true,
        configure: (proxy) => {
          proxy.on('proxyRes', (proxyRes) => {
            const contentType = proxyRes.headers['content-type'] ?? ''
            if (typeof contentType === 'string' && contentType.includes('text/event-stream')) {
              // 告诉下游（Vite dev server / 浏览器）这条连接保持活跃、禁用任何压缩/缓冲。
              proxyRes.headers['cache-control'] = 'no-cache, no-transform'
              proxyRes.headers['x-accel-buffering'] = 'no'
              delete proxyRes.headers['content-length']
            }
          })
        },
      },
    },
  },
})
