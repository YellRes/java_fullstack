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

const props = defineProps<{
  accountId: number
  accountName: string
  accountError: string
  signingOut: boolean
}>()
const emit = defineEmits<{ logout: [] }>()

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
} = useResearch(props.accountId)
const question = shallowRef('')
const latest = computed(() => history.value.find(task => task.status === 'DONE'))
const historyOpen = shallowRef(false)
const taskDate = new Intl.DateTimeFormat('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', hour: '2-digit', minute: '2-digit' })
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
  <div class="app-shell min-h-dvh md:grid md:grid-cols-[17.5rem_minmax(0,1fr)]">
    <header class="mobile-app-bar glass glass-refract sticky z-20 mx-2 flex min-w-0 items-center justify-between gap-2 rounded-2xl border px-3 py-2 text-sidebar-foreground md:hidden">
      <a class="flex min-w-0 items-center gap-2.5 rounded-sm text-sidebar-foreground no-underline" href="#" @click.prevent="start">
        <span class="brand-mark size-8 rounded-lg" aria-hidden="true"></span>
        <span class="min-w-0">
          <strong class="block text-base leading-tight font-semibold tracking-tight">BiliScout</strong>
          <span v-if="mode" class="block text-xs text-muted-foreground">{{ mode.demo ? '离线演示' : 'B 站实时采集' }}</span>
        </span>
      </a>
      <div class="flex shrink-0 items-center gap-1.5">
        <DialogRoot v-model:open="historyOpen">
          <DialogTrigger as-child>
            <Button class="min-h-11 border-sidebar-border bg-transparent px-2.5 text-sidebar-foreground hover:bg-sidebar-accent hover:text-sidebar-foreground dark:border-sidebar-border dark:bg-transparent dark:hover:bg-sidebar-accent" type="button" variant="outline">
              <History aria-hidden="true" />
              研究记录
              <span v-if="runningTasks.length" class="size-1.5 rounded-full bg-primary" aria-hidden="true"></span>
            </Button>
          </DialogTrigger>
          <DialogPortal>
            <DialogOverlay class="fixed inset-0 z-40 bg-black/50" />
            <DialogContent
              :aria-describedby="undefined"
              class="mobile-history fixed inset-x-0 bottom-0 z-50 mx-auto flex w-full max-w-xl flex-col rounded-t-2xl border border-sidebar-border bg-sidebar text-sidebar-foreground shadow-2xl outline-none"
            >
              <div class="flex shrink-0 items-center justify-between gap-3 border-b border-sidebar-border px-4 py-2">
                <div>
                  <DialogTitle class="text-lg font-semibold">研究记录</DialogTitle>
                  <p v-if="runningTasks.length" class="text-xs text-muted-foreground">{{ runningTasks.length }} 项进行中</p>
                </div>
                <DialogClose as-child>
                  <Button class="min-h-11 text-sidebar-foreground hover:bg-sidebar-accent hover:text-sidebar-foreground" type="button" variant="ghost">关闭</Button>
                </DialogClose>
              </div>
              <div class="flex min-h-0 flex-col px-2.5 py-2">
                <div class="mb-2 flex items-center justify-between gap-2 border-b border-border px-2 pb-2">
                  <span class="truncate text-sm" :title="accountName">{{ accountName }}</span>
                  <Button type="button" variant="ghost" :disabled="signingOut" @click="emit('logout')">退出</Button>
                </div>
                <ResearchHistory :tasks="history" :selected-id="selected?.id" @open="openHistoryTask" />
              </div>
            </DialogContent>
          </DialogPortal>
        </DialogRoot>
        <Button class="min-h-11 px-2.5 dark:border-sidebar-border dark:bg-transparent dark:hover:bg-sidebar-accent" variant="outline" type="button" aria-label="新建选购" @click="start">
          <Plus aria-hidden="true" /> 新建
        </Button>
      </div>
    </header>
    <aside class="glass hidden text-sidebar-foreground md:sticky md:top-3 md:m-3 md:mr-0 md:flex md:h-[calc(100dvh-1.5rem)] md:flex-col md:overflow-hidden md:rounded-3xl md:border">
      <div class="px-4 pt-6 pb-4">
        <a class="flex items-center gap-3 rounded-md text-sidebar-foreground no-underline" href="#" @click.prevent="start">
          <span class="brand-mark size-10 rounded-xl" aria-hidden="true"></span>
          <span>
            <strong class="block text-lg leading-none font-semibold tracking-tight">BiliScout</strong>
            <small class="mt-1.5 block text-xs text-muted-foreground">B 站视频选购调研</small>
          </span>
        </a>
        <Button class="mt-6 h-10 w-full justify-start gap-2 bg-card px-3 dark:border-sidebar-border dark:bg-card dark:hover:bg-sidebar-accent" variant="outline" type="button" @click="start">
          <Plus />
          新建选购
        </Button>
      </div>
      <nav class="flex min-h-0 min-w-0 flex-1 flex-col px-3 pb-3" aria-label="研究记录">
        <h2 class="eyebrow mb-2 flex items-center justify-between px-2">
          <span>研究记录</span>
          <span v-if="runningTasks.length" class="inline-flex items-center gap-1.5 font-medium tracking-normal text-sidebar-primary">
            <span class="size-1.5 rounded-full bg-sidebar-primary motion-safe:animate-pulse" aria-hidden="true"></span>{{ runningTasks.length }} 项进行中
          </span>
        </h2>
        <ResearchHistory :tasks="history" :selected-id="selected?.id" @open="openHistoryTask" />
      </nav>
      <div class="flex items-center justify-between gap-2 border-t border-border px-4 py-3">
        <div class="min-w-0">
          <p class="truncate text-sm font-medium">{{ accountName }}</p>
        </div>
        <Button type="button" variant="ghost" :disabled="signingOut" @click="emit('logout')">退出</Button>
      </div>
    </aside>
    <main class="min-w-0">
      <!-- 悬浮顶栏上方的空隙：滚上去的内容在这里淡出，不和顶栏抢 -->
      <div class="pointer-events-none sticky top-0 z-[9] -mb-3 hidden h-6 bg-gradient-to-b from-background via-background/70 to-transparent md:block" aria-hidden="true"></div>
      <header class="glass glass-refract sticky top-3 z-10 mx-4 hidden min-h-12 items-center justify-between gap-3 rounded-full border px-6 sm:mx-8 md:flex">
        <div class="flex min-w-0 flex-wrap items-center gap-2 text-sm">
          <a class="font-medium text-foreground no-underline hover:text-primary" href="#" @click.prevent="start">选购工作台</a>
          <span v-if="selected" class="truncate text-muted-foreground">/ {{ report ? '研究报告' : '任务详情' }}</span>
        </div>
        <Badge v-if="mode" variant="outline" class="h-6 gap-1.5 px-2.5 text-muted-foreground">
          <span class="size-1.5 rounded-full" :class="mode.demo ? 'bg-warning' : 'bg-good'"></span>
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
        <p v-if="accountError || error" class="mb-4 rounded-lg notice-warn px-3 py-2 text-sm" role="alert">{{ accountError || error }}</p>
        <div v-if="selected" class="mx-auto max-w-3xl">
          <h1 class="text-3xl leading-[1.15] font-semibold tracking-[-0.035em] [overflow-wrap:anywhere] sm:text-[2.75rem]">{{ selected.question }}</h1>
          <p v-if="selected.createdAt" class="mt-2 flex flex-wrap items-center gap-x-5 gap-y-1 text-sm text-muted-foreground">
            <time :datetime="selected.createdAt + 'Z'">{{ taskDate.format(new Date(selected.createdAt + 'Z')) }}</time>
            <template v-if="!mode?.demo">
              <span>{{ selected.recentDays ? `只看近 ${Math.round(selected.recentDays / 30)} 个月的视频` : '不限视频发布时间' }}</span>
            </template>
          </p>
          <div v-if="selected.status === 'FAILED'" class="mt-4 rounded-lg notice-warn px-3 py-3 text-sm" role="alert">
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
  /* 手机顶栏离标题近，底色比桌面顶栏更实 */
  background: color-mix(in srgb, var(--background) 88%, transparent);
  top: calc(0.5rem + env(safe-area-inset-top, 0px));
  margin-top: calc(0.5rem + env(safe-area-inset-top, 0px));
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
