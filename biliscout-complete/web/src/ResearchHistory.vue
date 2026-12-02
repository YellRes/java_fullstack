<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { Search } from '@lucide/vue'
import { Input } from '@/components/ui/input'
import { api, isTaskFinished, statusLabel, type Task } from './research'

const props = defineProps<{ tasks: Task[]; selectedId?: number }>()
const emit = defineEmits<{ open: [taskId: number] }>()
const query = ref('')
const trimmedQuery = computed(() => query.value.trim())
const matches = shallowRef<Task[]>([])
const searching = ref(false)
const searchError = ref(false)
const visibleTasks = computed(() => {
  if (!trimmedQuery.value) return props.tasks
  const latest = new Map(props.tasks.map(task => [task.id, task]))
  return matches.value.map(task => latest.get(task.id) ?? task)
})

watch(trimmedQuery, (value, _, onCleanup) => {
  matches.value = []
  searchError.value = false
  searching.value = Boolean(value)
  if (!value) return

  const request = new AbortController()
  const timer = setTimeout(async () => {
    try {
      const result = await api<Task[]>('/api/tasks?' + new URLSearchParams({ q: value }), { signal: request.signal })
      if (!request.signal.aborted) matches.value = result
    } catch {
      if (!request.signal.aborted) searchError.value = true
    } finally {
      if (!request.signal.aborted) searching.value = false
    }
  }, 250)
  onCleanup(() => {
    clearTimeout(timer)
    request.abort()
  })
})

const historyDate = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit',
})
</script>

<template>
  <div class="flex min-h-0 min-w-0 flex-1 flex-col">
    <label class="relative mb-2 block shrink-0">
      <span class="sr-only">搜索研究记录</span>
      <Search class="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-sidebar-foreground/50" aria-hidden="true" />
      <Input v-model="query" type="search" maxlength="500" placeholder="搜索研究记录" class="h-11 border-transparent bg-[var(--glass-card)] pl-9 text-sidebar-foreground placeholder:text-sidebar-foreground/45 focus-visible:border-sidebar-ring dark:bg-[var(--glass-card)] md:h-9" />
    </label>
    <div class="min-h-0 overflow-y-auto overscroll-contain" :aria-busy="searching">
      <p v-if="searching" class="px-2 py-2 text-sm text-muted-foreground" role="status">正在搜索…</p>
      <p v-else-if="searchError" class="px-2 py-2 text-sm text-destructive" role="alert">搜索暂时失败，请重试。</p>
      <p v-else-if="!visibleTasks.length" class="px-2 py-2 text-sm text-muted-foreground" role="status">
        {{ trimmedQuery ? '没有匹配的研究记录' : '还没有研究记录' }}
      </p>
      <ul v-else class="min-w-0 space-y-0.5">
        <li v-for="task in visibleTasks" :key="task.id">
          <button
            type="button"
            class="grid min-h-11 w-full min-w-0 grid-cols-[minmax(0,1fr)] gap-1 rounded-lg px-3 py-2.5 text-left text-sidebar-foreground/85 transition-colors hover:bg-sidebar-accent hover:text-sidebar-foreground md:px-2.5 md:py-2"
            :class="task.id === selectedId ? 'bg-sidebar-accent text-sidebar-accent-foreground' : ''"
            :aria-current="task.id === selectedId ? 'true' : undefined"
            @click="emit('open', task.id)"
          >
            <span class="text-sm leading-snug font-medium [overflow-wrap:anywhere] md:truncate">{{ task.question }}</span>
            <span class="flex flex-wrap items-center justify-between gap-x-2 gap-y-1 text-xs text-muted-foreground tabular-nums">
              <span class="inline-flex items-center gap-1.5">
                <span
                  class="size-1.5 rounded-full"
                  :class="task.status === 'DONE' ? 'bg-good' : task.status === 'FAILED' ? 'bg-destructive' : 'bg-warning motion-safe:animate-pulse'"
                  aria-hidden="true"
                ></span>
                {{ statusLabel(task.status) }}
              </span>
              <time v-if="task.createdAt" :datetime="task.createdAt + 'Z'">{{ historyDate.format(new Date(task.createdAt + 'Z')) }}</time>
            </span>
            <span v-if="!isTaskFinished(task.status) && task.progress" class="text-xs text-sidebar-primary [overflow-wrap:anywhere] md:truncate">
              {{ task.progress }}
            </span>
          </button>
        </li>
      </ul>
    </div>
  </div>
</template>
