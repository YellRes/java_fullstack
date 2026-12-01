<script setup lang="ts">
import { onMounted, onUnmounted, ref, shallowRef } from 'vue'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import App from './App.vue'
import { api } from './research'

type Profile = { id: number; name: string }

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
  pending.value = true
  error.value = ''
  const action = mode.value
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
  <main v-else class="grid min-h-dvh place-items-center bg-background px-4 py-8">
    <section class="w-full max-w-sm rounded-2xl border border-border bg-card p-6 shadow-sm">
      <h1 class="text-2xl font-semibold tracking-tight">BiliScout</h1>
      <p v-if="loading" class="mt-3 text-sm text-muted-foreground" role="status">正在检查登录状态…</p>
      <form v-else class="mt-5 grid gap-4" @submit.prevent="submitCredentials">
        <p v-if="mode === 'activate'" class="text-sm text-muted-foreground">
          使用原来的用户名和管理员提供的一次性激活码，设置密码后即可查看原有历史。
        </p>
        <div class="grid gap-1.5">
          <label for="account-name" class="text-sm font-medium">用户名</label>
          <Input id="account-name" v-model="name" autocomplete="username" maxlength="60" required :disabled="pending" />
        </div>
        <div v-if="mode === 'activate'" class="grid gap-1.5">
          <label for="account-activation" class="text-sm font-medium">一次性激活码</label>
          <Input id="account-activation" v-model="activationCode" type="password" autocomplete="off"
            autocapitalize="off" spellcheck="false" maxlength="43" required :disabled="pending" />
        </div>
        <div class="grid gap-1.5">
          <label for="account-password" class="text-sm font-medium">{{ mode === 'login' ? '密码' : '新密码' }}</label>
          <Input :key="mode" id="account-password" v-model="password" type="password"
            :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
            :minlength="mode === 'login' ? undefined : 15" maxlength="128" required :disabled="pending"
            :aria-describedby="mode === 'login' ? undefined : 'account-password-hint'" />
          <p v-if="mode !== 'login'" id="account-password-hint" class="text-xs text-muted-foreground">
            至少 15 个字符。
          </p>
        </div>
        <p v-if="error" class="text-sm text-destructive" role="alert">{{ error }}</p>
        <Button type="submit" class="min-h-11" :disabled="pending">
          {{ pending ? '正在处理…' : labels[mode] }}
        </Button>
        <div class="flex flex-wrap items-center justify-between gap-2">
          <Button v-if="mode !== 'login'" type="button" variant="link" class="px-0"
            :disabled="pending" @click="changeMode('login')">返回登录</Button>
          <template v-else>
            <Button type="button" variant="link" class="px-0"
              :disabled="pending" @click="changeMode('register')">注册账号</Button>
            <Button type="button" variant="link" class="px-0"
              :disabled="pending" @click="changeMode('activate')">激活旧账号</Button>
          </template>
        </div>
      </form>
    </section>
  </main>
</template>
