import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'

export type Task = {
  id: number
  question: string
  status: string
  createdAt: string
  progress: string
  error: string | null
  recentDays?: number | null
}
export type Source = { id: string; title: string; seconds: number | null; url: string | null; commentText?: string | null }
export type Claim = { text: string; sources: Source[]; category?: string }
export type Comparison = { name: string; assessment?: Claim | null }
export type ProductMention = {
  brand: string
  product: string
  sources: Source[]
  score: number | null
  rank: number | null
  feedbackCount: number
  videoSources?: number | null
  commentSources?: number | null
  reasons: { positive: boolean; quote: string; source: Source }[]
}
export function productName({ brand, product }: ProductMention) {
  if (brand && product.toLowerCase().startsWith(brand.toLowerCase())) return product
  return [brand, product].filter(Boolean).join(' · ')
}

export type Report = {
  demo: boolean
  overview: string
  findings: Claim[]
  excluded: { title: string; reason: string; source: Source }[]
  candidates: number
  collected: number
  collectedComments: number | null
  noSubtitles: number
  unavailable: number
  unreviewed: number
  used: number
  keywords: string[]
  warnings: string[]
  products: ProductMention[]
  publishedAfter?: number | null
  conclusion?: Claim | null
  comparison?: Comparison[]
  relatedReviews?: Source[]
}

const warnings: Record<string, string> = {
  QUEUED: '排队中',
  REWRITING_QUERY: '识别问题主题',
  SEARCHING: '搜索视频',
  COLLECTING: '采集材料',
  JUDGING_ADS: '分析视频',
  EXTRACTING: '提取观点',
  SUMMARIZING: '汇总报告',
  DONE: '已完成',
  FAILED: '失败',
}
export const statusLabel = (status: string) => warnings[status] ?? status
export const isTaskFinished = (status: string) => status === 'DONE' || status === 'FAILED'

const DEFAULT_TITLE = 'BiliScout · 视频调研'

function readSavedTaskId(key: string): number | null {
  try {
    const raw = localStorage.getItem(key)
    if (!raw) return null
    const id = Number(raw)
    return Number.isInteger(id) && id > 0 ? id : null
  } catch {
    return null
  }
}

function writeSavedTaskId(key: string, id: number | null) {
  try {
    if (id == null) localStorage.removeItem(key)
    else localStorage.setItem(key, String(id))
  } catch {
    // Ignore storage quota or private-mode restrictions.
  }
}

export async function api<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetch(url, init)
  if (response.status === 401 && url.startsWith('/api/tasks')) {
    window.dispatchEvent(new Event('biliscout:unauthorized'))
  }
  const data = await response.json().catch(() => null)
  if (!response.ok || data?.code !== 0) {
    throw new Error(data?.message || '服务暂不可用，请稍后重试。')
  }
  return data.data as T
}

export function jsonPost(question: string, recentDays?: number): RequestInit {
  return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ question, recentDays }) }
}

export function useResearch(accountId: number) {
  const lastTaskKey = `biliscout.lastTaskId.${accountId}`
  const mode = shallowRef<{ demo: boolean; ready: boolean }>()
  const history = shallowRef<Task[]>([])
  const selected = shallowRef<Task>()
  const report = shallowRef<Report>()
  const error = ref('')
  const submitting = ref(false)
  const loading = ref(false)
  const completedNotice = shallowRef<Task>()
  const runningTasks = computed(() => history.value.filter(task => !isTaskFinished(task.status)))
  let revision = 0
  let disposed = false
  let events: EventSource | undefined
  let pollTimer: ReturnType<typeof setInterval> | undefined

  function updateDocumentTitle(tasks: Task[]) {
    const active = tasks.filter(task => !isTaskFinished(task.status)).length
    document.title = active > 0 ? `(${active} 项后台研究中) ${DEFAULT_TITLE}` : DEFAULT_TITLE
  }

  function stopPolling() {
    if (pollTimer) {
      clearInterval(pollTimer)
      pollTimer = undefined
    }
  }

  function ensurePolling() {
    const hasActive = history.value.some(task => !isTaskFinished(task.status))
    updateDocumentTitle(history.value)
    if (!hasActive) {
      stopPolling()
      return
    }
    if (!pollTimer) {
      pollTimer = setInterval(() => {
        void syncHistory()
      }, 3000)
    }
  }

  async function syncHistory() {
    try {
      const previous = new Map(history.value.map(task => [task.id, task]))
      const tasks = await api<Task[]>('/api/tasks')
      if (disposed) return
      history.value = tasks
      for (const task of tasks) {
        const before = previous.get(task.id)
        if (selected.value?.id === task.id) {
          const changed =
            selected.value.status !== task.status
            || selected.value.progress !== task.progress
            || selected.value.error !== task.error
          if (changed || (task.status === 'DONE' && !report.value)) {
            await applyTask(task, revision)
          }
        } else if (before && !isTaskFinished(before.status) && task.status === 'DONE') {
          completedNotice.value = task
        }
      }
      ensurePolling()
    } catch {
      // Transient polling errors recover automatically on the next tick.
    }
  }

  function record(task: Task) {
    history.value = [task, ...history.value.filter(row => row.id !== task.id)].sort((a, b) => b.id - a.id)
    ensurePolling()
  }

  async function applyTask(task: Task, targetRevision: number) {
    if (targetRevision !== revision) return
    selected.value = task
    record(task)
    if (isTaskFinished(task.status)) events?.close()
    if (task.status === 'DONE') {
      try {
        const data = await api<Report>('/api/tasks/' + task.id + '/report')
        if (targetRevision === revision) {
          report.value = data
          error.value = ''
        }
      } catch (problem) {
        if (targetRevision === revision) error.value = (problem as Error).message
      }
    }
  }

  function reset() {
    ++revision
    events?.close()
    selected.value = undefined
    report.value = undefined
    error.value = ''
    loading.value = false
    writeSavedTaskId(lastTaskKey, null)
    window.history.replaceState(null, '', location.pathname + location.search)
  }

  function dismissNotice() {
    completedNotice.value = undefined
  }

  async function open(id: number, initial?: Task) {
    const current = ++revision
    events?.close()
    selected.value = initial
    report.value = undefined
    error.value = ''
    loading.value = true
    if (completedNotice.value?.id === id) completedNotice.value = undefined
    writeSavedTaskId(lastTaskKey, id)
    window.history.replaceState(null, '', '#task-' + id)

    try {
      const task = initial ?? await api<Task>('/api/tasks/' + id)
      if (current !== revision) return
      await applyTask(task, current)
      if (current !== revision || isTaskFinished(task.status)) return
      events = new EventSource('/api/tasks/' + id + '/events')
      events.addEventListener('task', event => {
        error.value = ''
        void applyTask(JSON.parse(event.data) as Task, current)
      })
      events.onerror = () => {
        if (current === revision) {
          void syncHistory()
        }
      }
    } catch (problem) {
      if (current === revision) error.value = (problem as Error).message
    } finally {
      if (current === revision) loading.value = false
    }
  }

  async function submit(question: string, recentDays?: number) {
    if (submitting.value) return
    const current = revision
    submitting.value = true
    error.value = ''
    try {
      const created = await api<Task>('/api/tasks', jsonPost(question, recentDays))
      if (disposed) return
      record(created)
      if (current === revision) void open(created.id, created)
    } catch (problem) {
      if (current === revision) error.value = (problem as Error).message
    } finally {
      submitting.value = false
    }
  }

  onMounted(async () => {
    try {
      const [config, tasks] = await Promise.all([api<{ demo: boolean; ready: boolean }>('/api/config'), api<Task[]>('/api/tasks')])
      if (disposed) return
      mode.value = config
      history.value = tasks
      ensurePolling()
      const match = location.hash.match(/^#task-(\d+)$/)
      if (match?.[1] && revision === 0) {
        void open(Number(match[1]))
        return
      }
      const savedId = readSavedTaskId(lastTaskKey)
      const savedTask = savedId != null ? tasks.find(task => task.id === savedId) : undefined
      if (savedTask && revision === 0) {
        void open(savedTask.id, savedTask)
      }
    } catch (problem) {
      error.value = (problem as Error).message
    }
  })

  onBeforeUnmount(() => {
    disposed = true
    ++revision
    events?.close()
    stopPolling()
    document.title = DEFAULT_TITLE
  })

  return {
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
  }
}
