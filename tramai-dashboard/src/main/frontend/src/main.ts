import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import './styles/tokens.css'

if (typeof document !== 'undefined' && !document.documentElement.hasAttribute('data-theme')) {
  document.documentElement.setAttribute('data-theme', 'dark')
}

const app = createApp(App)
app.use(createPinia())
app.use(router)
app.mount('#app')
