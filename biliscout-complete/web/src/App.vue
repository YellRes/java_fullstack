<script setup lang="ts">
import { ref } from 'vue'
import ResearchReport from './ResearchReport.vue'
import { statusLabel, useResearch } from './research'

const { mode, history, selected, report, error, submitting, loading, reset, open, submit } = useResearch()
const question = ref('')
const examples = ['什么枕头适合侧睡？', '手冲咖啡怎样控制研磨粗细？', '办公室用什么键盘更安静？']

function start() {
  question.value = ''
  reset()
}
</script>

<template>
  <div class="workspace">
    <aside class="sidebar">
      <div class="brand"><span class="brand-mark" aria-hidden="true">B</span><div><strong>BiliScout</strong><small>视频调研工作台</small></div></div>
      <button class="new" type="button" @click="start"><span aria-hidden="true">＋</span> 新建研究</button>
      <nav aria-label="研究记录">
        <h2>研究记录</h2>
        <p v-if="!history.length" class="empty-history">还没有研究记录</p>
        <ul v-else>
          <li v-for="task in history" :key="task.id">
            <button type="button" class="history-item" :aria-current="task.id === selected?.id ? 'true' : undefined" @click="open(task.id)">
              <span>{{ task.question }}</span><small>{{ statusLabel(task.status) }}</small>
            </button>
          </li>
        </ul>
      </nav>
    </aside>
    <main>
      <header class="top">
        <a href="#" @click.prevent="start">研究工作台</a>
        <span v-if="mode" class="mode">{{ mode.demo ? '离线演示' : 'B 站实时采集' }}</span>
      </header>
      <div class="content">
        <p v-if="error" class="warning" role="alert">{{ error }}</p>
        <div v-if="selected" class="task">
          <h1>{{ selected.question }}</h1>
          <div v-if="selected.status === 'FAILED'" class="warning" role="alert">
            <p>{{ selected.error || '研究失败。' }}</p>
            <button type="button" class="secondary" :disabled="submitting" @click="submit(selected.question)">重新研究</button>
          </div>
          <ResearchReport v-else-if="report" :key="selected.id" :report="report" :task-id="selected.id" />
          <div v-else class="progress" role="status">
            <span class="status">{{ statusLabel(selected.status) }}</span>
            <p>{{ selected.progress || '正在载入报告' }}</p>
            <progress v-if="selected.status !== 'DONE'" aria-label="研究进度"></progress>
            <button v-if="selected.status === 'DONE' && error" type="button" class="secondary" @click="open(selected.id)">重新载入报告</button>
          </div>
        </div>
        <p v-else-if="loading" role="status">正在载入研究…</p>
        <div v-else class="landing">
          <h1>你想研究什么？</h1>
          <p class="intro">从 B 站视频的字幕和评论里提取观点，生成附原视频时间点的报告。</p>
          <p v-if="mode?.demo" class="demo-note">演示使用虚构材料。选一个示例，体验报告和追问。</p>
          <p v-if="mode && !mode.ready" class="warning" role="status">请配置 DEEPSEEK_API_KEY 后启动实时研究。</p>
          <form action="/api/tasks" method="post" aria-label="新建研究" @submit.prevent="submit(question.trim())">
            <label for="question">研究问题</label>
            <textarea id="question" v-model="question" name="question" rows="3" maxlength="500" required placeholder="例如，什么枕头适合侧睡？"></textarea>
            <div class="actions">
              <span aria-hidden="true">{{ question.length }} / 500</span>
              <button class="primary" type="submit" :disabled="submitting || mode?.ready === false">{{ submitting ? '提交中…' : '开始研究' }} <span aria-hidden="true">↗</span></button>
            </div>
          </form>
          <div class="examples" aria-label="示例问题">
            <button v-for="example in examples" :key="example" class="secondary" type="button" @click="question = example">{{ example }}</button>
          </div>
        </div>
      </div>
    </main>
  </div>
</template>
