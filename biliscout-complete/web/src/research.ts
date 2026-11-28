import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'

export type Task = {
  id: number
  question: string
  status: string
  progress: string
  error: string | null
}
export type Source = { id: string; title: string; seconds: number | null; url: string | null; commentText?: string | null }
export type Claim = { text: string; sources: Source[]; category?: string }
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
}

const warnings: Record<string, string> = {
  QUEUED: '排队中',
  REWRITING_QUERY: '整理关键词',
  SEARCHING: '搜索视频',
  COLLECTING: '采集材料',
  JUDGING_ADS: '分析视频',
  EXTRACTING: '提取观点',
  SUMMARIZING: '汇总报告',
  DONE: '已完成',
  FAILED: '失败',
}
export const statusLabel = (status: string) => warnings[status] ?? status

export async function api<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetch(url, init)
  const data = await response.json().catch(() => null)
  if (!response.ok || data?.code !== 0) {
    throw new Error(data?.message || '服务暂不可用，请稍后重试。')
  }
  return data.data as T
}

export function jsonPost(question: string): RequestInit {
  return { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ question }) }
}

export function useResearch() {
  const mode = shallowRef<{ demo: boolean; ready: boolean }>()
  const history = shallowRef<Task[]>([])
  const selected = shallowRef<Task>()
  const report = shallowRef<Report>()
  const error = ref('')
  const submitting = ref(false)
  const loading = ref(false)
  let revision = 0
  let events: EventSource | undefined

  function reset() {
    ++revision
    events?.close()
    selected.value = undefined
    report.value = undefined
    error.value = ''
    loading.value = false
    window.history.replaceState(null, '', location.pathname + location.search)
  }

  function record(task: Task) {
    history.value = [task, ...history.value.filter(row => row.id !== task.id)].sort((a, b) => b.id - a.id)
  }

  async function open(id: number, initial?: Task) {
    const current = ++revision
    events?.close()
    selected.value = initial
    report.value = undefined
    error.value = ''
    loading.value = true
    window.history.replaceState(null, '', '#task-' + id)

    async function apply(task: Task) {
      if (current !== revision) return
      selected.value = task
      record(task)
      if (task.status === 'DONE' || task.status === 'FAILED') events?.close()
      if (task.status === 'DONE') {
        try {
          const data = await api<Report>('/api/tasks/' + id + '/report')
          if (current === revision) report.value = data
        } catch (problem) {
          if (current === revision) error.value = (problem as Error).message
        }
      }
    }

    try {
      const task = initial ?? await api<Task>('/api/tasks/' + id)
      if (current !== revision) return
      await apply(task)
      if (current !== revision || ['DONE', 'FAILED'].includes(task.status)) return
      events = new EventSource('/api/tasks/' + id + '/events')
      events.addEventListener('task', event => {
        error.value = ''
        void apply(JSON.parse(event.data) as Task)
      })
      events.onerror = () => {
        if (current === revision) error.value = '进度连接暂时中断，正在重连。'
      }
    } catch (problem) {
      if (current === revision) error.value = (problem as Error).message
    } finally {
      if (current === revision) loading.value = false
    }
  }

  async function submit(question: string) {
    if (submitting.value) return
    const current = revision
    submitting.value = true
    error.value = ''
    try {
      const created = await api<Task>('/api/tasks', jsonPost(question))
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
      mode.value = config
      history.value = tasks
      const match = location.hash.match(/^#task-(\d+)$/)
      if (match?.[1] && revision === 0) void open(Number(match[1]))
    } catch (problem) {
      error.value = (problem as Error).message
    }
  })
  onBeforeUnmount(() => events?.close())

  return { mode, history, selected, report, error, submitting, loading, reset, open, submit }
}
