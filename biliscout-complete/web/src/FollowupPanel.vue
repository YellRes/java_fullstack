<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { jsonPost, type Claim } from './research'
import SourceList from './SourceList.vue'

defineProps<{ taskId: number; demo: boolean }>()
const question = ref('')
const asked = ref('')
const busy = ref(false)
const status = ref('')
const error = ref('')
const claims = ref<Claim[]>([])
let request: AbortController | undefined

async function ask(taskId: number) {
  const query = question.value.trim()
  if (!query || busy.value) return
  const current = new AbortController()
  request = current
  asked.value = query
  status.value = '正在检索…'
  error.value = ''
  claims.value = []
  busy.value = true
  let done = false

  function event(block: string) {
    const rows = block.split('\n')
    const type = rows.find(row => row.startsWith('event:'))?.slice(6).trim()
    const data = rows.filter(row => row.startsWith('data:')).map(row => row.slice(5).trimStart()).join('\n')
    let value
    try { value = JSON.parse(data) } catch { value = data }
    if (type === 'claim') claims.value.push(value as Claim)
    if (type === 'status' || type === 'insufficient') status.value = String(value)
    if (type === 'retrieval') status.value = '检索方式：' + value
    if (type === 'failure') throw new Error(String(value))
    if (type === 'done') done = true
  }

  try {
    const response = await fetch('/api/tasks/' + taskId + '/followup', { ...jsonPost(query), signal: current.signal })
    if (response.status === 401) {
      window.dispatchEvent(new Event('biliscout:unauthorized'))
      return
    }
    if (!response.ok) {
      const payload = await response.json().catch(() => null)
      throw new Error(payload?.message || '无法开始追问。')
    }
    if (!response.body) throw new Error('浏览器无法读取回答。')
    const reader = response.body.pipeThrough(new TextDecoderStream()).getReader()
    try {
      let pending = ''
      for (;;) {
        const part = await reader.read()
        if (part.done) break
        pending += part.value
        const blocks = pending.split(/\r?\n\r?\n/)
        pending = blocks.pop() ?? ''
        for (const block of blocks) event(block.replaceAll('\r\n', '\n'))
      }
    } finally {
      await reader.cancel().catch(() => {})
      reader.releaseLock()
    }
    if (!done) throw new Error('回答连接已中断，可以重新提问。')
  } catch (problem) {
    if (!current.signal.aborted) error.value = (problem as Error).message
  } finally {
    busy.value = false
  }
}

onBeforeUnmount(() => request?.abort())
</script>

<template>
  <Card class="rounded-2xl ring-border" aria-labelledby="followup-title">
    <CardHeader>
      <CardTitle id="followup-title">继续追问</CardTitle>
    </CardHeader>
    <CardContent>
      <form :action="'/api/tasks/' + taskId + '/followup'" method="post" aria-labelledby="followup-title" @submit.prevent="ask(taskId)">
        <label class="mb-2 block text-sm font-medium" for="followup-question">追问问题</label>
        <div class="flex flex-col gap-2 sm:flex-row">
          <Input id="followup-question" v-model="question" class="h-10 min-w-0 bg-background max-sm:min-h-11 sm:flex-1" name="question" required maxlength="500" placeholder="例如，视频怎么比较支撑差异？" />
          <Button class="h-10 px-4 max-sm:min-h-11 max-sm:w-full" :disabled="busy" type="submit">{{ busy ? '回答中…' : '发送' }}</Button>
        </div>
      </form>
      <div v-if="asked" class="mt-4 border-t border-border pt-4">
        <strong>{{ asked }}</strong>
        <p class="mt-1 text-sm text-muted-foreground" role="status">{{ status }}</p>
        <p v-if="error" class="mt-2 rounded-lg notice-warn px-3 py-2 text-sm" role="alert">{{ error }}</p>
        <div v-for="(claim, index) in claims" :key="index" class="mt-3">
          <p>{{ claim.text }}</p>
          <SourceList :sources="claim.sources" />
        </div>
      </div>
    </CardContent>
  </Card>
</template>
