<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { ArrowUp, ChevronDown, Clock, MessageSquareText, Search } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import { Textarea } from '@/components/ui/textarea'
import { api, productName, statusLabel, type Report, type Task } from './research'
import ScoreMeter from './ScoreMeter.vue'

const props = defineProps<{
  mode?: { demo: boolean; ready: boolean }
  submitting: boolean
  latest?: Task
  runningTasks?: Task[]
}>()
const emit = defineEmits<{ submit: [question: string, recentDays: number]; 'open-report': [id: number] }>()

const question = defineModel<string>({ required: true })
const recentDays = shallowRef(0)
const steps = [
  { icon: Search, title: '搜相关测评视频', text: '按你的需求拆出关键词，去 B 站找测评和横评。' },
  { icon: MessageSquareText, title: '读字幕和热评', text: '去掉广告视频，从字幕和高赞评论里摘出试用反馈。' },
  { icon: Clock, title: '出报告，带时间点', text: '每条理由都标出处，点开直接跳到原视频那一秒。' },
]
const examples = [
  { label: '侧睡枕头', question: '300 元以内，侧睡用什么枕头？' },
  { label: '手冲磨豆机', question: '500 元以内，手冲咖啡买哪款手摇磨豆机？' },
  { label: '静音键盘', question: '500 元以内，办公室用哪款键盘更安静？' },
]
const canSubmit = computed(() => !props.submitting && Boolean(question.value.trim()) && props.mode?.ready === true)

const preview = shallowRef<Report>()
const ranked = computed(() => preview.value?.products?.filter(product => product.score != null).slice(0, 3) ?? [])

watch(() => props.latest?.id, async (id, _, onCleanup) => {
  preview.value = undefined
  if (id == null) return
  const request = new AbortController()
  onCleanup(() => request.abort())
  try {
    const latestReport = await api<Report>('/api/tasks/' + id + '/report', { signal: request.signal })
    if (!request.signal.aborted) preview.value = latestReport
  } catch {
    // The full report remains available through its own entry point.
  }
}, { immediate: true })

function useExample(example: string) {
  question.value = example
  document.getElementById('question')?.focus()
}

// Ctrl/⌘ + Enter 直接提交
function submitByKey() {
  if (canSubmit.value) emit('submit', question.value.trim(), recentDays.value)
}
</script>

<template>
  <div class="mx-auto flex max-w-3xl flex-col gap-12 pt-2 sm:gap-16 sm:pt-10">
    <section class="flex flex-col items-center text-center">
      <p class="enter inline-flex items-center gap-2 rounded-full glass-card border px-3 py-1 text-[0.8125rem] text-muted-foreground" style="--d: 0ms">
        <span class="size-1.5 rounded-full bg-primary" aria-hidden="true"></span>
        看 B 站测评和热评，替你做选购功课
      </p>
      <h1 class="enter mt-5 text-[2.5rem] leading-[1.05] font-semibold tracking-[-0.04em] sm:text-[4rem]" style="--d: 80ms">你想买什么？</h1>
      <p class="enter mt-4 max-w-[34rem] text-base leading-relaxed text-muted-foreground sm:text-lg" style="--d: 160ms">写下预算和用途，几分钟后拿到候选产品、推荐值，和每条结论的视频出处。</p>

      <p v-if="mode && !mode.ready" class="mt-6 w-full rounded-xl notice-warn px-3 py-2 text-left text-sm" role="status">请配置模型 API Key 后启动实时选购。</p>
      <form class="enter mt-8 w-full text-left" style="--d: 240ms" action="/api/tasks" method="post" aria-label="新建选购" @submit.prevent="emit('submit', question.trim(), recentDays)">
        <div class="composer glass glass-refract relative rounded-3xl border transition-[border-color,box-shadow] duration-150">
          <label for="question" class="sr-only">选购需求</label>
          <Textarea
            id="question"
            v-model="question"
            name="question"
            rows="3"
            maxlength="500"
            required
            class="min-h-24 resize-none rounded-3xl border-0 bg-transparent px-5 pt-5 text-base leading-relaxed shadow-none focus-visible:ring-0 sm:text-[1.0625rem] dark:bg-transparent"
            placeholder="例如：300 元以内，侧睡用什么枕头？希望有支撑，也别太硬。"
            @keydown.enter.ctrl.prevent="submitByKey"
            @keydown.enter.meta.prevent="submitByKey"
          />
          <div class="flex items-center justify-between gap-2 px-3 pt-1 pb-3">
            <div class="flex min-w-0 items-center gap-2">
              <label for="search-recent-days" class="sr-only">视频发布时间</label>
              <span class="relative inline-flex max-w-full">
                <select id="search-recent-days" v-model.number="recentDays" name="recentDays" class="glass-card min-h-11 max-w-full cursor-pointer appearance-none rounded-full border py-0 pr-9 pl-3.5 text-sm text-foreground sm:min-h-9">
                  <option :value="0">不限发布时间</option>
                  <option :value="180">近 6 个月</option>
                </select>
                <ChevronDown class="pointer-events-none absolute top-1/2 right-3 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden="true" />
              </span>
              <span class="hidden text-xs text-muted-foreground tabular-nums sm:inline" aria-hidden="true">{{ question.length }}/500</span>
            </div>
            <Button class="h-11 gap-2 rounded-full px-5 text-[0.9375rem] sm:h-10" type="submit" :disabled="!canSubmit">
              {{ submitting ? '提交中…' : '生成报告' }}
              <ArrowUp class="size-4" aria-hidden="true" />
            </Button>
          </div>
        </div>
      </form>
      <div class="enter mt-4 flex flex-wrap items-center justify-center gap-2" style="--d: 320ms" aria-label="选购示例">
        <Button
          v-for="example in examples"
          :key="example.question"
          variant="outline"
          size="sm"
          class="h-9 rounded-full glass-card px-3.5 text-[0.8125rem] text-muted-foreground hover:text-foreground max-sm:min-h-11"
          type="button"
          :title="example.question"
          @click="useExample(example.question)"
        >{{ example.label }}</Button>
      </div>
      <p v-if="mode?.demo" class="mt-4 text-[0.8125rem] text-muted-foreground">离线演示中，报告用的是虚构材料。</p>
    </section>

    <section v-if="runningTasks?.length" aria-labelledby="running-title" role="status">
      <h2 id="running-title" class="flex items-center gap-2 text-sm font-medium">
        <span class="size-2 animate-pulse rounded-full bg-primary" aria-hidden="true"></span>
        后台研究进行中（{{ runningTasks.length }}）
        <span class="ml-2 font-normal text-muted-foreground">关掉页面也会继续</span>
      </h2>
      <ul class="mt-3 divide-y divide-border rounded-2xl glass-card border">
        <li v-for="task in runningTasks" :key="task.id">
          <button type="button" class="flex w-full items-baseline justify-between gap-4 px-4 py-3 text-left transition-colors hover:bg-muted/60" @click="emit('open-report', task.id)">
            <span class="min-w-0">
              <span class="block font-medium [overflow-wrap:anywhere] sm:truncate">{{ task.question }}</span>
              <span class="mt-0.5 block text-[0.8125rem] text-muted-foreground [overflow-wrap:anywhere] sm:truncate">{{ task.progress || '排队中' }}</span>
            </span>
            <span class="shrink-0 text-[0.8125rem] text-primary">{{ statusLabel(task.status) }}</span>
          </button>
        </li>
      </ul>
    </section>

    <section v-if="latest" aria-labelledby="preview-title">
      <h2 id="preview-title" class="text-sm font-medium text-muted-foreground">最近一份报告</h2>
      <button type="button" class="lift mt-3 block w-full rounded-2xl glass-card border p-5 text-left sm:p-6" @click="emit('open-report', latest.id)">
        <span class="flex items-start justify-between gap-4">
          <span class="text-lg leading-snug font-semibold tracking-tight [overflow-wrap:anywhere]">{{ latest.question }}</span>
          <span class="shrink-0 text-sm text-primary">查看报告</span>
        </span>
        <span v-if="ranked.length" class="mt-5 grid gap-x-8 gap-y-4 sm:grid-cols-3">
          <span v-for="product in ranked" :key="JSON.stringify([product.brand, product.product])" class="block min-w-0">
            <span class="flex items-baseline justify-between gap-2">
              <span class="min-w-0 truncate text-sm font-medium">{{ productName(product) }}</span>
              <span class="font-mono text-sm font-medium tabular-nums">{{ product.score }}</span>
            </span>
            <ScoreMeter :score="product.score ?? 0" :leader="product.rank === 1" compact />
          </span>
        </span>
        <span v-else-if="preview?.findings[0]" class="mt-3 line-clamp-2 block text-base leading-relaxed text-muted-foreground">{{ preview.findings[0].text }}</span>
      </button>
    </section>

    <section v-else aria-labelledby="how-title">
      <h2 id="how-title" class="text-sm font-medium text-muted-foreground">它怎么做</h2>
      <ol class="mt-3 grid gap-3 sm:grid-cols-3">
        <li v-for="step in steps" :key="step.title" class="rounded-2xl glass-card border p-5">
          <component :is="step.icon" class="size-5" aria-hidden="true" />
          <h3 class="mt-4 text-base font-semibold">{{ step.title }}</h3>
          <p class="mt-1.5 text-sm leading-relaxed text-muted-foreground">{{ step.text }}</p>
        </li>
      </ol>
    </section>
  </div>
</template>

<style scoped>
/* 玻璃边缘用全局配方；获得焦点时外圈泛主色光 */
.composer {
  box-shadow: var(--glass-edges), 0 12px 32px rgb(0 0 0 / 0.06);
}
.composer:focus-within {
  box-shadow: var(--glass-edges), 0 0 0 1px color-mix(in srgb, var(--ring) 45%, transparent),
    0 0 28px color-mix(in srgb, var(--ring) 28%, transparent);
}
@media (prefers-color-scheme: dark) {
  .composer {
    box-shadow: var(--glass-edges), 0 12px 32px rgb(0 0 0 / 0.35);
  }
}
</style>
