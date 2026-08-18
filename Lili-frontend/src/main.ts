import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'

import App from './App.vue'
import router from './router'
import { pinia } from './stores/pinia'
import './assets/main.css'
// favicon 由 src/assets 导入并动态注入到 <head>，不再走 public/ 目录
import faviconUrl from './assets/favicon.ico'

const faviconLink = document.querySelector<HTMLLinkElement>("link[rel~='icon']")
if (faviconLink) {
  faviconLink.href = faviconUrl
} else {
  const link = document.createElement('link')
  link.rel = 'icon'
  link.type = 'image/x-icon'
  link.href = faviconUrl
  document.head.appendChild(link)
}

const app = createApp(App)

app.use(pinia)
app.use(router)
app.use(ElementPlus)

app.mount('#app')
