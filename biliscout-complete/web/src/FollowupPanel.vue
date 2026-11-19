<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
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
    if (type === 'retrieval') status.value = '检索方式 · ' + value
    if (type === 'failure') throw new Error(String(value))
    if (type === 'done') done = true
  }

  try {
    const response = await fetch('/api/tasks/' + taskId + '/followup', { ...jsonPost(query), signal: current.signal })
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
  <section class="followup" aria-labelledby="followup-title">
    <h2 id="followup-title">继续追问</h2>
    <form :action="'/api/tasks/' + taskId + '/followup'" method="post" aria-labelledby="followup-title" @submit.prevent="ask(taskId)">
      <label for="followup-question">追问问题</label>
      <div class="ask-row">
        <input id="followup-question" v-model="question" name="question" required maxlength="500" placeholder="例如，视频怎么比较支撑差异？">
        <button class="primary" :disabled="busy" type="submit">{{ busy ? '回答中…' : '发送' }}</button>
      </div>
    </form>
    <div v-if="asked" class="answer">
      <strong>{{ asked }}</strong>
      <p role="status">{{ status }}</p>
      <p v-if="error" class="warning" role="alert">{{ error }}</p>
      <div v-for="(claim, index) in claims" :key="index">
        <p>{{ claim.text }}</p>
        <SourceList :sources="claim.sources" />
      </div>
    </div>
  </section>
</template>
