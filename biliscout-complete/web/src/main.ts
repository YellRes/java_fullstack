import { createApp } from 'vue'
import '@fontsource-variable/geist'
import '@fontsource-variable/geist-mono'
import AccountGate from './AccountGate.vue'
import './style.css'

createApp(AccountGate).mount('#app')

// 玻璃高光跟着指针走
document.addEventListener('pointermove', event => {
  const glass = (event.target as Element | null)?.closest?.<HTMLElement>('.glass, .glass-card, [data-slot="card"]')
  if (!glass) return
  const box = glass.getBoundingClientRect()
  glass.style.setProperty('--mx', `${event.clientX - box.left}px`)
  glass.style.setProperty('--my', `${event.clientY - box.top}px`)
}, { passive: true })
