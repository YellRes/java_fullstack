<script setup lang="ts">
import { computed, shallowRef, watch } from 'vue'
import { History, Plus } from '@lucide/vue'
import { useMediaQuery } from '@vueuse/core'
import { DialogClose, DialogContent, DialogOverlay, DialogPortal, DialogRoot, DialogTitle, DialogTrigger } from 'reka-ui'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import ResearchComposer from './ResearchComposer.vue'
import ResearchHistory from './ResearchHistory.vue'
import ResearchLoading from './ResearchLoading.vue'
import ResearchReport from './ResearchReport.vue'
import { useResearch } from './research'

const {
  mode,
  history,
  runningTasks,
  selected,
  report,
  error,
  submitting,
  loading,
  completedNotice,
  dismissNotice,
  reset,
  open,
  submit,
} = useResearch()
const question = shallowRef('')
const latest = computed(() => history.value.find(task => task.status === 'DONE'))
const historyOpen = shallowRef(false)
const desktop = useMediaQuery('(min-width: 48rem)')
watch(desktop, wide => {
  if (wide) historyOpen.value = false
})

function openHistoryTask(id: number) {
  historyOpen.value = false
  void open(id)
  if (!desktop.value) window.scrollTo({ top: 0 })
}

function start() {
  question.value = ''
  reset()
  if (!desktop.value) window.scrollTo({ top: 0 })
}
</script>

<template>
  <div class="app-shell min-h-dvh bg-background md:grid md:grid-cols-[17.5rem_minmax(0,1fr)]">
    <header class="mobile-app-bar sticky top-0 z-20 flex min-w-0 items-center justify-between gap-2 border-b border-border bg-sidebar px-4 pb-2 md:hidden">
      <a class="min-w-0 rounded-sm text-foreground no-underline" href="#" @click.prevent="start">
        <strong class="block text-base leading-tight tracking-tight">BiliScout</strong>
        <span v-if="mode" class="block text-xs text-muted-foreground">{{ mode.demo ? '离线演示' : 'B 站实时' }}</span>
      </a>
      <div class="flex shrink-0 items-center gap-1.5">
        <DialogRoot v-model:open="historyOpen">
          <DialogTrigger as-child>
            <Button class="min-h-11 px-2.5" type="button" variant="outline">
              <History aria-hidden="true" />
              研究记录
              <span v-if="runningTasks.length" class="size-1.5 rounded-full bg-primary" aria-hidden="true"></span>
            </Button>
          </DialogTrigger>
          <DialogPortal>
            <DialogOverlay class="fixed inset-0 z-40 bg-foreground/35" />
            <DialogContent
              :aria-describedby="undefined"
              class="mobile-history fixed inset-x-0 bottom-0 z-50 mx-auto flex w-full max-w-xl flex-col rounded-t-2xl border border-border bg-sidebar text-sidebar-foreground shadow-lg outline-none"
            >
              <div class="flex shrink-0 items-center justify-between gap-3 border-b border-border px-4 py-2">
                <div>
                  <DialogTitle class="text-lg font-semibold">研究记录</DialogTitle>
                  <p v-if="runningTasks.length" class="text-xs text-muted-foreground">{{ runningTasks.length }} 项进行中</p>
                </div>
                <DialogClose as-child>
                  <Button class="min-h-11" type="button" variant="ghost">关闭</Button>
                </DialogClose>
              </div>
              <div class="flex min-h-0 flex-col px-2.5 py-2">
                <ResearchHistory :tasks="history" :selected-id="selected?.id" @open="openHistoryTask" />
              </div>
            </DialogContent>
          </DialogPortal>
        </DialogRoot>
        <Button class="min-h-11 px-2.5" type="button" aria-label="新建选购" @click="start">
          <Plus aria-hidden="true" /> 新建
        </Button>
      </div>
    </header>
    <aside class="hidden bg-sidebar md:sticky md:top-0 md:flex md:h-dvh md:flex-col md:border-r md:border-sidebar-border">
      <div class="flex items-center justify-between gap-3 px-4 py-4 md:block md:px-4 md:pt-6">
        <div class="flex items-center gap-3">
          <span class="grid size-10 place-items-center rounded-xl bg-primary text-primary-foreground shadow-sm" aria-hidden="true">
            <span class="ml-0.5 block h-0 w-0 border-y-[6px] border-l-[10px] border-y-transparent border-l-current"></span>
          </span>
          <div>
            <strong class="block text-lg leading-none tracking-tight">BiliScout</strong>
            <small class="mt-1 block text-xs text-muted-foreground">选购助手</small>
          </div>
        </div>
        <Button class="h-10 md:mt-5 md:w-full" type="button" @click="start">
          <Plus />
          新建选购
        </Button>
      </div>
      <nav class="flex min-h-0 min-w-0 flex-1 flex-col px-3 pb-3" aria-label="研究记录">
        <h2 class="mb-2 px-2 text-xs font-medium text-muted-foreground">
          研究记录<template v-if="runningTasks.length"> · {{ runningTasks.length }} 项进行中</template>
        </h2>
        <ResearchHistory :tasks="history" :selected-id="selected?.id" @open="openHistoryTask" />
      </nav>
    </aside>
    <main class="min-w-0">
      <header class="hidden min-h-14 items-center justify-between gap-3 border-b border-border bg-card/80 px-8 backdrop-blur md:flex">
        <div class="flex min-w-0 flex-wrap items-center gap-2 text-sm">
          <a class="font-medium text-foreground no-underline hover:underline" href="#" @click.prevent="start">选购工作台</a>
          <span v-if="selected" class="truncate text-muted-foreground">/ {{ report ? '研究报告' : '任务详情' }}</span>
        </div>
        <Badge v-if="mode" variant="secondary" class="h-6 gap-1.5 px-2.5">
          <span class="size-1.5 rounded-full" :class="mode.demo ? 'bg-amber-600' : 'bg-emerald-600'"></span>
          {{ mode.demo ? '离线演示' : 'B 站实时采集' }}
        </Badge>
      </header>
      <div class="mx-auto min-w-0 max-w-6xl px-4 py-5 sm:px-8 sm:py-10">
        <div
          v-if="completedNotice"
          class="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-lg border border-primary/25 bg-accent px-3.5 py-2.5 text-sm text-accent-foreground"
          role="status"
        >
          <span class="min-w-0 [overflow-wrap:anywhere] max-sm:basis-full">后台研究已完成：<strong>{{ completedNotice.question }}</strong></span>
          <div class="flex max-w-full flex-wrap items-center gap-2 max-sm:w-full max-sm:justify-end">
            <Button class="max-sm:min-h-11" size="sm" type="button" @click="open(completedNotice.id, completedNotice)">查看报告</Button>
            <Button class="max-sm:min-h-11" size="sm" variant="ghost" type="button" @click="dismissNotice">关闭</Button>
          </div>
        </div>
        <p v-if="error" class="mb-4 rounded-lg border border-amber-200 bg-amber-50 px-3 py-2 text-sm text-amber-950" role="alert">{{ error }}</p>
        <div v-if="selected" class="mx-auto max-w-3xl">
          <h1 class="text-2xl leading-tight font-semibold tracking-tight [overflow-wrap:anywhere] sm:text-4xl sm:text-balance">{{ selected.question }}</h1>
          <div v-if="selected.status === 'FAILED'" class="mt-4 rounded-lg border border-amber-200 bg-amber-50 px-3 py-3 text-sm text-amber-950" role="alert">
            <p>{{ selected.error || '研究失败。' }}</p>
            <Button class="mt-3 h-10" variant="outline" type="button" :disabled="submitting" @click="submit(selected.question, selected.recentDays ?? undefined)">重新研究</Button>
          </div>
          <ResearchReport v-else-if="report" :key="selected.id" :report="report" :task-id="selected.id" />
          <ResearchLoading
            v-else
            :task-id="selected.id"
            :created-at="selected.createdAt"
            :status="selected.status"
            :progress-text="selected.progress"
            :has-error="Boolean(error)"
            :can-leave="true"
            @retry="open(selected.id)"
            @leave="start"
          />
        </div>
        <div v-else-if="loading" class="mx-auto max-w-3xl">
          <ResearchLoading progress-text="正在载入研究…" />
        </div>
        <ResearchComposer v-else v-model="question" :mode="mode" :submitting="submitting"
          :latest="latest" :running-tasks="runningTasks" @submit="submit" @open-report="id => open(id)" />
      </div>
    </main>
  </div>
</template>

<style scoped>
.mobile-app-bar {
  padding-top: calc(0.5rem + env(safe-area-inset-top, 0px));
}

.mobile-history {
  max-height: min(38rem, calc(88dvh - env(safe-area-inset-top, 0px)));
  padding-left: env(safe-area-inset-left, 0px);
  padding-right: env(safe-area-inset-right, 0px);
  padding-bottom: env(safe-area-inset-bottom, 0px);
}

@media (width < 48rem) {
  .app-shell {
    padding-left: env(safe-area-inset-left, 0px);
    padding-right: env(safe-area-inset-right, 0px);
    padding-bottom: env(safe-area-inset-bottom, 0px);
  }
}
</style>
