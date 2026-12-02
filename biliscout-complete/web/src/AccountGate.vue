<script setup lang="ts">
import { onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import App from './App.vue'
import { api } from './research'

type Profile = { id: number; name: string }

const minPasswordLength = 5
const profile = shallowRef<Profile | null>(null)
const loading = ref(true)
const pending = ref(false)
const error = ref('')
const name = ref('')
const password = ref('')
const activationCode = ref('')
const mode = ref<'login' | 'register' | 'activate'>('login')
const labels = {
  login: '登录',
  register: '注册',
  activate: '激活旧账号',
}
const sessionChanged = 'biliscout.accountChanged'
let revision = 0

async function restore() {
  const current = ++revision
  loading.value = true
  error.value = ''
  try {
    const result = await api<Profile | null>('/api/account')
    if (current === revision) profile.value = result
  } catch (problem) {
    if (current === revision) error.value = (problem as Error).message
  } finally {
    if (current === revision) loading.value = false
  }
}

function notifyOtherTabs() {
  try {
    localStorage.setItem(sessionChanged, String(Date.now()))
  } catch {
    // Session cookies still work when local storage is unavailable.
  }
}

function onStorage(event: StorageEvent) {
  if (event.key === sessionChanged) {
    profile.value = null
    void restore()
  }
}

function expire() {
  if (!profile.value) return
  profile.value = null
  error.value = '登录已过期，请重新登录。'
}

function changeMode(next: typeof mode.value) {
  mode.value = next
  password.value = ''
  activationCode.value = ''
  error.value = ''
}

async function submitCredentials() {
  if (pending.value) return
  const action = mode.value
  if (action !== 'login' && [...password.value].length < minPasswordLength) {
    error.value = `请输入至少 ${minPasswordLength} 个字符的密码。`
    return
  }
  pending.value = true
  error.value = ''
  const credentials = { name: name.value.trim(), password: password.value }
  const endpoint = action === 'login' ? '/api/account' : `/api/account/${action}`
  const data = action === 'activate'
    ? { credentials, code: activationCode.value.trim() }
    : credentials
  try {
    const signedIn = await api<Profile>(endpoint, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(data),
    })
    ++revision
    loading.value = false
    changeMode('login')
    profile.value = signedIn
    notifyOtherTabs()
  } catch (problem) {
    error.value = (problem as Error).message
  } finally {
    pending.value = false
  }
}

async function signOut() {
  if (pending.value) return
  pending.value = true
  error.value = ''
  try {
    await api<null>('/api/account/logout', { method: 'POST' })
    window.history.replaceState(null, '', location.pathname + location.search)
    ++revision
    loading.value = false
    profile.value = null
    name.value = ''
    changeMode('login')
    notifyOtherTabs()
  } catch (problem) {
    error.value = (problem as Error).message
  } finally {
    pending.value = false
  }
}

onMounted(() => {
  window.addEventListener('storage', onStorage)
  window.addEventListener('biliscout:unauthorized', expire)
  void restore()
})
onUnmounted(() => {
  window.removeEventListener('storage', onStorage)
  window.removeEventListener('biliscout:unauthorized', expire)
})
</script>

<template>
  <App
    v-if="profile"
    :key="profile.id"
    :account-id="profile.id"
    :account-name="profile.name"
    :signing-out="pending"
    :account-error="error"
    @logout="signOut"
  />
  <main v-else class="account-entry grid min-h-dvh place-items-center">
    <section class="account-panel w-full max-w-sm" aria-labelledby="account-heading">
      <div class="flex items-center gap-2.5 text-sm font-semibold">
        <span class="brand-mark size-8 rounded-[0.65rem]" aria-hidden="true"></span>
        <span>BiliScout</span>
      </div>
      <h1 id="account-heading" class="mt-6 text-3xl leading-tight font-semibold">{{ labels[mode] }}</h1>
      <p v-if="loading" class="mt-4 text-sm text-muted-foreground" role="status">正在检查登录状态…</p>
      <form v-else class="mt-5 grid gap-4" @submit.prevent="submitCredentials">
        <p v-if="mode === 'activate'" class="text-sm text-muted-foreground">
          使用原来的用户名和管理员提供的一次性激活码，设置密码后即可查看原有历史。
        </p>
        <div class="grid gap-1.5">
          <label for="account-name" class="text-sm font-medium">用户名</label>
          <Input id="account-name" v-model="name" class="account-field h-12 rounded-2xl px-3.5"
            autocomplete="username" maxlength="60" required :disabled="pending" />
        </div>
        <div v-if="mode === 'activate'" class="grid gap-1.5">
          <label for="account-activation" class="text-sm font-medium">一次性激活码</label>
          <Input id="account-activation" v-model="activationCode" class="account-field h-12 rounded-2xl px-3.5"
            type="password" autocomplete="off"
            autocapitalize="off" spellcheck="false" maxlength="43" required :disabled="pending" />
        </div>
        <div class="grid gap-1.5">
          <label for="account-password" class="text-sm font-medium">{{ mode === 'login' ? '密码' : '新密码' }}</label>
          <Input :key="mode" id="account-password" v-model="password" class="account-field h-12 rounded-2xl px-3.5"
            type="password"
            :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
            :minlength="mode === 'login' ? undefined : minPasswordLength" maxlength="128" required :disabled="pending"
            :aria-describedby="mode === 'login' ? undefined : 'account-password-hint'" />
          <p v-if="mode !== 'login'" id="account-password-hint" class="text-xs text-muted-foreground">
            至少 {{ minPasswordLength }} 个字符。
          </p>
        </div>
        <p v-if="error" class="text-sm text-destructive" role="alert">{{ error }}</p>
        <Button type="submit" class="account-submit mt-1 min-h-12 rounded-full" :disabled="pending">
          {{ pending ? '正在处理…' : labels[mode] }}
        </Button>
        <div class="grid grid-cols-2 gap-2">
          <template v-if="mode === 'login'">
            <Button type="button" variant="ghost" class="account-action min-h-11 rounded-full"
              :disabled="pending" @click="changeMode('register')">注册账号</Button>
            <Button type="button" variant="ghost" class="account-action min-h-11 rounded-full"
              :disabled="pending" @click="changeMode('activate')">激活旧账号</Button>
          </template>
          <Button v-else type="button" variant="ghost" class="account-action col-span-2 min-h-11 rounded-full"
            :disabled="pending" @click="changeMode('login')">返回登录</Button>
        </div>
      </form>
    </section>
  </main>
</template>

<style scoped>
.account-entry {
  --glass-blue: #a6c9ff;
  --glass-cyan: #a9deda;
  --glass-rim: rgb(255 255 255 / 0.76);
  --glass-sheen: rgb(255 255 255 / 0.48);
  --glass-shadow: rgb(24 58 111 / 0.16);
  position: relative;
  isolation: isolate;
  overflow: clip;
  padding: max(1.75rem, env(safe-area-inset-top)) max(1rem, env(safe-area-inset-right))
    max(1.75rem, env(safe-area-inset-bottom)) max(1rem, env(safe-area-inset-left));
  background:
    radial-gradient(ellipse at 20% 18%, var(--glass-blue), transparent 62%),
    radial-gradient(ellipse at 78% 82%, var(--glass-cyan), transparent 58%),
    var(--background);
}

.account-entry::before,
.account-entry::after {
  position: absolute;
  z-index: -1;
  inset: 50% auto auto 50%;
  width: max(56rem, 95vw);
  height: clamp(18rem, 53vh, 35rem);
  border: 1px solid var(--glass-rim);
  border-radius: 50%;
  background: linear-gradient(165deg, var(--glass-sheen), transparent 58%);
  box-shadow: inset 0 1px 1px var(--glass-sheen), 0 24px 62px var(--glass-shadow);
  content: '';
  pointer-events: none;
}

.account-entry::before {
  transform: translate(-54%, -62%) rotate(-24deg);
}

.account-entry::after {
  transform: translate(-37%, -25%) rotate(23deg);
}

.account-panel {
  padding: clamp(1.25rem, 5vw, 2rem);
  border: 1px solid var(--glass-rim);
  border-radius: 2rem;
  background: var(--card);
  box-shadow: inset 0 1px 0 var(--glass-sheen), inset 0 0 0 1px var(--glass-sheen),
    0 20px 55px var(--glass-shadow), 0 4px 12px var(--glass-shadow);
}

@supports ((backdrop-filter: blur(1px)) or (-webkit-backdrop-filter: blur(1px))) {
  .account-panel {
    background: linear-gradient(145deg, color-mix(in srgb, var(--card) 79%, transparent),
      color-mix(in srgb, var(--card) 46%, transparent));
    -webkit-backdrop-filter: blur(25px) saturate(155%);
    backdrop-filter: blur(25px) saturate(155%);
  }
}

.account-field {
  background: color-mix(in srgb, var(--card) 53%, transparent);
  box-shadow: inset 0 1px 1px var(--glass-shadow);
}

.account-field:focus-visible {
  outline: 2px solid var(--ring);
  outline-offset: 1px;
}

.account-submit {
  background-image: linear-gradient(180deg, var(--glass-sheen), transparent 58%);
  background-blend-mode: soft-light;
  box-shadow: inset 0 1px 0 var(--glass-sheen), 0 4px 14px var(--glass-shadow);
}

.account-action {
  border-color: var(--border);
  background: color-mix(in srgb, var(--card) 34%, transparent);
}

.account-action:hover {
  background: color-mix(in srgb, var(--card) 72%, transparent);
}

@media (prefers-color-scheme: dark) {
  .account-entry {
    --glass-blue: #1b3b66;
    --glass-cyan: #102f38;
    --glass-rim: rgb(191 222 255 / 0.22);
    --glass-sheen: rgb(191 222 255 / 0.12);
    --glass-shadow: rgb(0 5 15 / 0.42);
  }
}

@media (prefers-reduced-transparency: reduce) {
  .account-panel {
    background: var(--card);
    -webkit-backdrop-filter: none;
    backdrop-filter: none;
  }
}
</style>
