<script setup lang="ts">
import { computed } from 'vue'

// 推荐值刻度条：外观借用视频进度条，满分 100；第 1 名用主色
const props = defineProps<{ score: number; compact?: boolean; leader?: boolean }>()
const value = computed(() => Math.max(0, Math.min(100, props.score)))
</script>

<template>
  <div
    class="score-meter"
    :class="{ compact, leader }"
    role="meter"
    aria-label="推荐值"
    aria-valuemin="0"
    aria-valuemax="100"
    :aria-valuenow="value"
    :style="{ '--score': value + '%' }"
  >
    <span class="track" aria-hidden="true">
      <span class="fill"></span>
      <span v-for="tick in [25, 50, 75]" :key="tick" class="tick" :style="{ left: tick + '%' }"></span>
      <span class="head"></span>
    </span>
  </div>
</template>

<style scoped>
.score-meter {
  --meter: var(--foreground);
  padding-block: 0.5rem;
}
.leader {
  --meter: var(--primary);
}
.track {
  position: relative;
  display: block;
  height: 0.3125rem;
  border-radius: 999px;
  background: var(--muted);
}
.fill {
  position: absolute;
  inset: 0 auto 0 0;
  width: var(--score);
  border-radius: inherit;
  background: var(--meter);
}
.tick {
  position: absolute;
  top: 50%;
  width: 2px;
  height: 0.3125rem;
  transform: translate(-50%, -50%);
  background: var(--card);
}
.head {
  position: absolute;
  top: 50%;
  left: var(--score);
  width: 0.8125rem;
  height: 0.8125rem;
  border-radius: 999px;
  transform: translate(-50%, -50%);
  background: var(--card);
  box-shadow: 0 0 0 2px var(--meter);
}
.compact {
  padding-block: 0.375rem;
}
.compact .track,
.compact .tick {
  height: 0.25rem;
}
.compact .head {
  display: none;
}
</style>
