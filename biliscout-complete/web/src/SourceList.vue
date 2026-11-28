<script setup lang="ts">
import type { Source } from './research'

defineProps<{ sources: Source[] }>()

function timestamp(seconds: number | null) {
  if (seconds == null) return '评论'
  return Math.floor(seconds / 60) + ':' + String(seconds % 60).padStart(2, '0')
}
</script>

<template>
  <ul class="sources" aria-label="来源">
    <li v-for="source in sources" :key="source.id">
      <a v-if="source.url" class="source" :href="source.url" target="_blank" rel="noopener noreferrer">
        <span>{{ source.title }}</span>
        <span class="timestamp">{{ timestamp(source.seconds) }}</span>
        <span aria-hidden="true">↗</span>
      </a>
      <span v-else class="source">
        <span>{{ source.title }}</span>
        <span class="timestamp">{{ timestamp(source.seconds) }}</span>
      </span>
      <details v-if="source.commentText" class="comment-excerpt">
        <summary>查看评论摘录</summary>
        <blockquote>{{ source.commentText }}</blockquote>
      </details>
    </li>
  </ul>
</template>
