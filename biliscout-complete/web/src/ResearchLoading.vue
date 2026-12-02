<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { statusLabel } from './research'

const props = defineProps<{
  taskId?: number
  createdAt?: string
  status?: string
  progressText?: string
  hasError?: boolean
  canLeave?: boolean
}>()

const emit = defineEmits<{ retry: []; leave: [] }>()

const clips = [
  { time: '01:42', tag: '字幕 ✓', barWidth: 'w-4/5' },
  { time: '03:18', tag: '热评 +28', barWidth: 'w-3/4' },
  { time: '05:06', tag: '字幕 ✓', barWidth: 'w-full' },
  { time: '07:51', tag: '观点提炼', barWidth: 'w-2/3' },
  { time: '09:15', tag: '去广告 ✓', barWidth: 'w-5/6' },
]

const stagePercents: Record<string, number> = {
  QUEUED: 8,
  REWRITING_QUERY: 16,
  SEARCHING: 26,
  COLLECTING: 36,
  JUDGING_ADS: 82,
  EXTRACTING: 88,
  SUMMARIZING: 94,
  DONE: 98,
}

const isDoneError = computed(() => props.status === 'DONE' && props.hasError)
const isAnimating = computed(() => !isDoneError.value)
const badgeText = computed(() => (props.status ? statusLabel(props.status) : '载入中'))

const parsedCounts = computed(() => {
  const match = props.progressText?.match(/(\d+)\s*\/\s*(\d+)/)
  if (!match) return null
  const current = Number(match[1])
  const total = Number(match[2])
  if (!Number.isFinite(current) || !Number.isFinite(total) || total <= 0) return null
  return { current: Math.min(current, total), total }
})

const progressPercent = computed(() => {
  if (props.status === 'COLLECTING' && parsedCounts.value) {
    const ratio = parsedCounts.value.current / parsedCounts.value.total
    return Math.round(28 + ratio * 50)
  }
  return props.status ? (stagePercents[props.status] ?? 20) : 22
})

const progressSummary = computed(() => {
  if (parsedCounts.value) {
    return `${parsedCounts.value.current} / ${parsedCounts.value.total}（${progressPercent.value}%）`
  }
  return `${progressPercent.value}%`
})

const now = ref(Date.now())
const openedAt = ref(now.value)
let timer: ReturnType<typeof setInterval> | undefined

function stopTimer() {
  if (timer) {
    clearInterval(timer)
    timer = undefined
  }
}

function startTimer() {
  stopTimer()
  now.value = openedAt.value = Date.now()
  if (!isAnimating.value) return
  timer = setInterval(() => {
    now.value = Date.now()
  }, 1000)
}

watch(
  () => [props.taskId, isAnimating.value] as const,
  ([, active], prev) => {
    if (!active) {
      stopTimer()
      return
    }
    if (!prev || props.taskId !== prev[0] || !prev[1]) {
      startTimer()
    }
  },
  { immediate: true },
)

onBeforeUnmount(stopTimer)

const formattedElapsed = computed(() => {
  const started = props.createdAt ? Date.parse(props.createdAt + 'Z') : NaN
  const elapsed = Math.max(0, Math.floor((now.value - (Number.isFinite(started) ? started : openedAt.value)) / 1000))
  const minutes = String(Math.floor(elapsed / 60)).padStart(2, '0')
  const seconds = String(elapsed % 60).padStart(2, '0')
  return `${minutes}:${seconds}`
})
</script>

<template>
  <div class="mt-6 rounded-xl glass-card p-4 shadow-sm ring-1 ring-foreground/10 sm:p-5" role="status" aria-live="polite">
    <div class="flex flex-wrap items-center justify-between gap-x-3 gap-y-2">
      <Badge variant="secondary" class="gap-1.5">
        <span
          class="size-1.5 rounded-full"
          :class="isDoneError ? 'bg-warning' : 'bg-primary status-dot-pulse'"
          aria-hidden="true"
        ></span>
        {{ badgeText }}
      </Badge>
      <div v-if="!isDoneError" class="flex flex-wrap items-center gap-x-3 gap-y-1">
        <span class="font-mono text-xs font-semibold tabular-nums text-primary">{{ progressSummary }}</span>
        <span
          v-if="isAnimating"
          class="timecode shrink-0"
          aria-live="off"
          :aria-label="`已用时 ${formattedElapsed}`"
          title="自提交任务开始计时"
        >{{ formattedElapsed }}</span>
      </div>
    </div>

    <div
      v-if="isAnimating"
      class="film-viewport relative mt-3 rounded-lg border border-border bg-muted/70 px-2 py-1.5 sm:mt-4 sm:py-3"
      aria-hidden="true"
    >
      <div class="film-track">
        <div
          v-for="(clip, index) in [...clips, ...clips]"
          :key="index"
          class="flex h-10 w-28 shrink-0 flex-col justify-between rounded-md border border-border bg-card px-2.5 py-1 shadow-xs sm:h-14 sm:py-2"
        >
          <div class="flex items-center justify-between gap-1 text-[11px]">
            <span class="timecode !min-w-0 !px-1.5 !py-0.5 !text-[10px]">{{ clip.time }}</span>
            <span class="truncate text-[10px] text-muted-foreground">{{ clip.tag }}</span>
          </div>
          <div class="hidden space-y-1 sm:block">
            <div class="h-1.5 rounded-full bg-border/90" :class="clip.barWidth"></div>
            <div class="h-1 w-1/2 rounded-full bg-border/60"></div>
          </div>
        </div>
      </div>
      <div class="scan-beam"></div>
    </div>

    <div class="mt-3 flex min-w-0 items-start gap-2.5 sm:mt-4">
        <div v-if="isAnimating" class="flex h-3.5 shrink-0 items-end gap-0.5" aria-hidden="true">
          <span class="eq-bar h-3.5" style="animation-delay: 0s"></span>
          <span class="eq-bar h-3.5" style="animation-delay: 0.18s"></span>
          <span class="eq-bar h-3.5" style="animation-delay: 0.36s"></span>
          <span class="eq-bar h-3.5" style="animation-delay: 0.12s"></span>
        </div>
        <p class="min-w-0 text-sm text-muted-foreground [overflow-wrap:anywhere]">
          {{ progressText || '正在载入报告' }}
        </p>
    </div>

    <div
      v-if="status !== 'DONE'"
      class="mt-3 h-1.5 w-full overflow-hidden rounded-full bg-muted"
      role="progressbar"
      aria-label="研究进度"
      aria-valuemin="0"
      aria-valuemax="100"
      :aria-valuenow="progressPercent"
    >
      <div
        class="shimmer-progress h-full rounded-full transition-[width] duration-500 ease-out"
        :style="{ width: progressPercent + '%' }"
      ></div>
    </div>

    <Button
      v-if="isDoneError"
      class="mt-4 h-10"
      variant="outline"
      type="button"
      @click="emit('retry')"
    >
      重新载入报告
    </Button>

    <div
      v-if="canLeave && status && status !== 'DONE'"
      class="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-border pt-3 text-xs text-muted-foreground"
    >
      <span>任务已在后台持续运行，关闭页面或切换提问都不会中断，稍后回来可继续查看。</span>
      <Button class="max-sm:min-h-11" variant="outline" size="sm" type="button" @click="emit('leave')">
        先去搜别的，后台继续
      </Button>
    </div>
  </div>
</template>

<style scoped>
.film-viewport {
  overflow: hidden;
  mask-image: linear-gradient(90deg, transparent, #000 12%, #000 88%, transparent);
  -webkit-mask-image: linear-gradient(90deg, transparent, #000 12%, #000 88%, transparent);
}

.film-track {
  display: flex;
  gap: 0.625rem;
  width: max-content;
  animation: film-scroll 8s linear infinite;
}

.scan-beam {
  position: absolute;
  bottom: 0;
  left: 50%;
  width: min(5rem, 25%);
  height: 2px;
  transform: translateX(-50%);
  pointer-events: none;
  background: linear-gradient(
    90deg,
    transparent,
    var(--primary) 28%,
    var(--primary) 72%,
    transparent
  );
}

.eq-bar {
  width: 3px;
  border-radius: 999px;
  background: var(--primary);
  transform-origin: bottom;
  animation: eq-bounce 1.1s ease-in-out infinite;
}

.shimmer-progress {
  background: linear-gradient(
    90deg,
    var(--primary) 0%,
    color-mix(in oklch, var(--primary) 60%, var(--background)) 50%,
    var(--primary) 100%
  );
  background-size: 200% 100%;
  animation: progress-flow 1.8s linear infinite;
}

.status-dot-pulse {
  animation: dot-pulse 1.8s ease-in-out infinite;
}

@keyframes film-scroll {
  0% {
    transform: translateX(0);
  }
  100% {
    transform: translateX(-50%);
  }
}

@keyframes eq-bounce {
  0%,
  100% {
    transform: scaleY(0.32);
    opacity: 0.45;
  }
  50% {
    transform: scaleY(1);
    opacity: 1;
  }
}

@keyframes progress-flow {
  0% {
    background-position: 200% 0;
  }
  100% {
    background-position: -200% 0;
  }
}

@keyframes dot-pulse {
  0%,
  100% {
    opacity: 1;
    transform: scale(1);
  }
  50% {
    opacity: 0.45;
    transform: scale(0.8);
  }
}

@media (prefers-reduced-motion: reduce) {
  .film-track,
  .eq-bar,
  .shimmer-progress,
  .status-dot-pulse {
    animation: none;
  }
}
</style>
