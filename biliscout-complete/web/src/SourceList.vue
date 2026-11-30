<script setup lang="ts">
import { ArrowUpRight } from '@lucide/vue'
import type { Source } from './research'

const props = defineProps<{ sources: Source[]; fallbackLabel?: string }>()

function sourceLabel(source: Source) {
  if (source.seconds == null) return props.fallbackLabel ?? (source.commentText ? '评论' : '视频')
  return Math.floor(source.seconds / 60) + ':' + String(source.seconds % 60).padStart(2, '0')
}
</script>

<template>
  <ul v-if="sources.length" class="mt-3 flex flex-col gap-1.5" aria-label="来源">
    <li v-for="source in sources" :key="source.id" class="min-w-0">
      <a
        v-if="source.url"
        class="flex items-center gap-2 rounded-lg border border-border bg-background px-2 py-1.5 text-sm text-foreground no-underline transition-colors hover:border-foreground/25 hover:bg-muted max-sm:min-h-11"
        :href="source.url"
        target="_blank"
        rel="noopener noreferrer"
      >
        <span class="timecode">{{ sourceLabel(source) }}</span>
        <span class="min-w-0 flex-1 [overflow-wrap:anywhere] max-sm:line-clamp-2 sm:truncate">{{ source.title }}</span>
        <ArrowUpRight class="size-3.5 shrink-0 text-muted-foreground" aria-hidden="true" />
      </a>
      <span v-else class="flex items-center gap-2 rounded-lg border border-border bg-background px-2 py-1.5 text-sm">
        <span class="timecode">{{ sourceLabel(source) }}</span>
        <span class="min-w-0 flex-1 [overflow-wrap:anywhere]">{{ source.title }}</span>
      </span>
      <details v-if="source.commentText" class="mt-1 text-sm">
        <summary class="cursor-pointer text-muted-foreground max-sm:min-h-11 max-sm:px-2 max-sm:py-3">查看评论摘录</summary>
        <blockquote class="mt-1 border-l-2 border-border pl-3 text-muted-foreground [overflow-wrap:anywhere]">{{ source.commentText }}</blockquote>
      </details>
    </li>
  </ul>
</template>
