<script setup lang="ts">
import { useTemplateRef } from 'vue'

defineProps<{ mode?: { demo: boolean; ready: boolean }; submitting: boolean }>()
const emit = defineEmits<{ submit: [question: string] }>()

const question = defineModel<string>({ required: true })
const questionInput = useTemplateRef<HTMLTextAreaElement>('questionInput')
const examples = [
  { topic: '居家生活', question: '什么枕头适合侧睡？' },
  { topic: '咖啡冲煮', question: '手冲咖啡怎样控制研磨粗细？' },
  { topic: '办公装备', question: '办公室用什么键盘更安静？' },
]

function useExample(example: string) {
  question.value = example
  questionInput.value?.focus()
}
</script>

<template>
  <div class="landing">
    <header class="hero">
      <div class="hero-copy">
        <h1>你想研究什么<span>？</span></h1>
        <p>从 B 站视频的字幕和评论里提取观点，生成附原视频时间点的报告。</p>
      </div>
      <div class="hero-art" aria-hidden="true">
        <span class="scan-line"></span>
        <span class="hero-play play-symbol"></span>
      </div>
    </header>

    <p v-if="mode && !mode.ready" class="warning" role="status">请配置 DEEPSEEK_API_KEY 后启动实时研究。</p>
    <form class="composer" action="/api/tasks" method="post" aria-label="新建研究" @submit.prevent="emit('submit', question.trim())">
      <label for="question">研究问题</label>
      <textarea
        id="question"
        ref="questionInput"
        v-model="question"
        name="question"
        rows="3"
        maxlength="500"
        required
        placeholder="例如，什么枕头适合侧睡？"
      ></textarea>
      <div class="actions">
        <span aria-hidden="true">{{ question.length }} / 500</span>
        <button class="primary" type="submit" :disabled="submitting || mode?.ready === false">
          {{ submitting ? '提交中…' : '开始研究' }} <span aria-hidden="true">→</span>
        </button>
      </div>
    </form>

    <section class="example-section" aria-labelledby="examples-title">
      <h2 id="examples-title">从示例开始</h2>
      <div class="examples">
        <button v-for="example in examples" :key="example.question" class="example" type="button" @click="useExample(example.question)">
          <span class="example-topic">{{ example.topic }}</span>
          <span class="example-question">{{ example.question }}</span>
          <span class="example-arrow" aria-hidden="true">↗</span>
        </button>
      </div>
      <p v-if="mode?.demo" class="demo-note">离线演示使用虚构材料。</p>
    </section>
  </div>
</template>
