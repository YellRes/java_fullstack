<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { ArrowRight } from '@lucide/vue'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card'
import { Textarea } from '@/components/ui/textarea'
import { api, productName, statusLabel, type Report, type Task } from './research'

const props = defineProps<{
  mode?: { demo: boolean; ready: boolean }
  submitting: boolean
  latest?: Task
  runningTasks?: Task[]
}>()
const emit = defineEmits<{ submit: [question: string, recentDays: number]; 'open-report': [id: number] }>()

const question = defineModel<string>({ required: true })
const recentDays = shallowRef(0)
const examples = [
  { label: '侧睡枕头', question: '300 元以内，侧睡用什么枕头？' },
  { label: '手冲磨豆机', question: '500 元以内，手冲咖啡买哪款手摇磨豆机？' },
  { label: '静音键盘', question: '500 元以内，办公室用哪款键盘更安静？' },
]

const preview = shallowRef<Report>()
const ranked = computed(() => preview.value?.products?.filter(product => product.score != null).slice(0, 2) ?? [])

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
</script>

<template>
  <div class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1.4fr)_minmax(18rem,0.85fr)] lg:gap-8">
    <div class="min-w-0">
      <header>
        <p class="text-sm font-medium text-primary">B 站视频调研</p>
        <h1 class="mt-1 text-3xl font-semibold tracking-tight text-balance sm:mt-2 sm:text-5xl">
          你想买什么<span class="text-primary">？</span>
        </h1>
        <p class="mt-2 max-w-xl text-sm text-muted-foreground sm:mt-3 sm:text-base">参考 B 站视频和网友评论，对比候选产品、推荐理由和出处。</p>
      </header>
      <ol class="mt-5 hidden flex-wrap gap-2 text-xs text-muted-foreground sm:flex">
        <li class="rounded-full bg-card px-3 py-1 shadow-sm ring-1 ring-foreground/10">搜索视频</li>
        <li class="rounded-full bg-card px-3 py-1 shadow-sm ring-1 ring-foreground/10">读字幕和热评</li>
        <li class="rounded-full bg-card px-3 py-1 shadow-sm ring-1 ring-foreground/10">报告带来源和时间点</li>
      </ol>

      <p v-if="mode && !mode.ready" class="mt-4 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-amber-950" role="status">请配置模型 API Key 后启动实时选购。</p>
      <form class="mt-4 min-w-0 sm:mt-5" action="/api/tasks" method="post" aria-label="新建选购" @submit.prevent="emit('submit', question.trim(), recentDays)">
        <Card class="shadow-sm">
          <CardHeader>
            <CardTitle>
              <label for="question">选购需求</label>
            </CardTitle>
          </CardHeader>
          <CardContent>
            <Textarea
              id="question"
              v-model="question"
              name="question"
              rows="4"
              maxlength="500"
              required
              class="min-h-24 bg-background text-base sm:min-h-32"
              placeholder="例如，300 元以内，侧睡用什么枕头？希望有支撑，也别太硬。"
            />
            <div class="mt-3 flex flex-wrap items-center justify-between gap-2">
              <div class="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 max-sm:w-full">
                <label for="search-recent-days" class="text-sm text-muted-foreground">发布时间</label>
                <select id="search-recent-days" v-model.number="recentDays" name="recentDays" class="min-h-11 max-w-full rounded-md border border-input bg-background px-2 text-base text-foreground sm:min-h-9 sm:text-sm">
                  <option :value="0">不限时间</option>
                  <option :value="180">最近 6 个月</option>
                </select>
                <span class="ml-auto text-xs tabular-nums text-muted-foreground sm:ml-1" aria-hidden="true">{{ question.length }} / 500</span>
              </div>
              <Button class="h-10 px-4 max-sm:min-h-11 max-sm:w-full" type="submit" :disabled="submitting || !question.trim() || mode?.ready !== true">
                {{ submitting ? '提交中…' : '生成选购报告' }}
                <ArrowRight />
              </Button>
            </div>
          </CardContent>
        </Card>
      </form>
      <div class="mt-4 flex flex-wrap items-center gap-2" aria-label="选购示例">
        <span class="text-sm text-muted-foreground">试试</span>
        <Button
          v-for="example in examples"
          :key="example.question"
          variant="outline"
          size="sm"
          class="h-8 rounded-full max-sm:min-h-11"
          type="button"
          :title="example.question"
          @click="useExample(example.question)"
        >{{ example.label }}</Button>
      </div>
      <div
        v-if="runningTasks?.length"
        class="mt-4 rounded-xl border border-primary/25 bg-accent/70 p-3.5 shadow-sm"
        role="status"
      >
        <div class="flex items-center justify-between gap-2 text-xs font-medium text-accent-foreground">
          <span class="inline-flex items-center gap-1.5">
            <span class="size-2 animate-pulse rounded-full bg-primary" aria-hidden="true"></span>
            后台研究进行中（{{ runningTasks.length }}）<span class="hidden sm:inline">· 下次打开页面仍可查看结果</span>
          </span>
        </div>
        <ul class="mt-2.5 space-y-2">
          <li
            v-for="task in runningTasks"
            :key="task.id"
            class="flex items-center justify-between gap-3 rounded-lg border border-border bg-card px-3 py-2 text-sm"
          >
            <div class="min-w-0">
              <p class="font-medium text-foreground [overflow-wrap:anywhere] sm:truncate">{{ task.question }}</p>
              <p class="mt-0.5 text-xs text-muted-foreground [overflow-wrap:anywhere] sm:truncate">
                {{ statusLabel(task.status) }} · {{ task.progress || '排队中' }}
              </p>
            </div>
            <Button size="sm" variant="outline" type="button" class="shrink-0" @click="emit('open-report', task.id)">
              查看进度
            </Button>
          </li>
        </ul>
      </div>
      <p v-if="mode?.demo" class="mt-3 text-sm text-muted-foreground">离线演示使用虚构材料。</p>
    </div>

    <Card class="min-w-0 shadow-sm" aria-labelledby="preview-title">
      <CardHeader class="border-b">
        <CardTitle id="preview-title" class="text-sm text-primary">{{ latest ? '最近的选购报告' : '选购报告包含什么' }}</CardTitle>
        <p v-if="latest" class="text-base font-semibold text-foreground [overflow-wrap:anywhere]">{{ latest.question }}</p>
      </CardHeader>
      <CardContent>
        <ol v-if="ranked.length" class="divide-y divide-border">
          <li v-for="product in ranked" :key="JSON.stringify([product.brand, product.product])" class="py-3 first:pt-0 last:pb-0">
            <div class="flex items-baseline justify-between gap-3">
              <strong class="min-w-0 text-sm [overflow-wrap:anywhere]">{{ productName(product) }}</strong>
              <span class="shrink-0 text-xl font-semibold tabular-nums text-primary">{{ product.score }}<small class="text-xs font-medium text-muted-foreground"> / 100</small></span>
            </div>
            <p v-if="product.reasons?.[0]" class="mt-1 text-sm text-muted-foreground">{{ product.reasons[0].quote }}</p>
            <small v-if="product.videoSources != null || product.commentSources != null" class="text-xs text-muted-foreground">{{ (product.videoSources ?? 0) + (product.commentSources ?? 0) }} 条来源</small>
            <small v-else class="text-xs text-muted-foreground">{{ product.feedbackCount }} 条反馈</small>
          </li>
        </ol>
        <p v-else-if="preview?.findings[0]" class="line-clamp-3 text-sm text-muted-foreground">{{ preview.findings[0].text }}</p>
        <dl v-else class="divide-y divide-border text-sm">
          <div class="flex justify-between gap-3 py-2.5 first:pt-0"><dt class="font-medium">候选产品</dt><dd class="text-muted-foreground">品牌和型号</dd></div>
          <div class="flex justify-between gap-3 py-2.5"><dt class="font-medium">推荐值</dt><dd class="text-muted-foreground">比较有充分反馈的产品</dd></div>
          <div class="flex justify-between gap-3 py-2.5 last:pb-0"><dt class="font-medium">评分理由</dt><dd class="text-muted-foreground">试用反馈和原文出处</dd></div>
        </dl>
        <Button v-if="latest" variant="link" class="mt-2 h-auto px-0" type="button" @click="emit('open-report', latest.id)">
          查看完整报告
          <ArrowRight />
        </Button>
      </CardContent>
    </Card>
  </div>
</template>
