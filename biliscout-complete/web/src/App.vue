<script setup lang="ts">
import { shallowRef } from 'vue'
import ResearchComposer from './ResearchComposer.vue'
import ResearchReport from './ResearchReport.vue'
import { statusLabel, useResearch } from './research'

const { mode, history, selected, report, error, submitting, loading, reset, open, submit } = useResearch()
const question = shallowRef('')

function start() {
  question.value = ''
  reset()
}
</script>

<template>
  <div class="workspace">
    <aside class="sidebar">
      <div class="brand">
        <span class="brand-mark" aria-hidden="true"><span class="play-symbol"></span></span>
        <div><strong>BiliScout</strong><small>视频调研工作台</small></div>
      </div>
      <button class="new" type="button" @click="start"><span aria-hidden="true">＋</span> 新建研究</button>
      <nav aria-label="研究记录">
        <h2>研究记录</h2>
        <p v-if="!history.length" class="empty-history">还没有研究记录</p>
        <ul v-else>
          <li v-for="task in history" :key="task.id">
            <button type="button" class="history-item" :aria-current="task.id === selected?.id ? 'true' : undefined" @click="open(task.id)">
              <span class="history-question">{{ task.question }}</span>
              <small :data-status="task.status">{{ statusLabel(task.status) }}</small>
            </button>
          </li>
        </ul>
      </nav>
    </aside>
    <main>
      <header class="top">
        <div class="location">
          <a href="#" @click.prevent="start">研究工作台</a>
          <span v-if="selected" class="location-current">{{ report ? '研究报告' : '任务详情' }}</span>
        </div>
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
        <ResearchComposer v-else v-model="question" :mode="mode" :submitting="submitting" @submit="submit" />
      </div>
    </main>
  </div>
</template>
