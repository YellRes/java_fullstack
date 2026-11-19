<script setup lang="ts">
import type { Report } from './research'
import FollowupPanel from './FollowupPanel.vue'
import SourceList from './SourceList.vue'

defineProps<{ report: Report; taskId: number }>()
</script>

<template>
  <div class="report">
    <p v-if="report.demo" class="demo-note">此报告由虚构演示材料生成，来源标题和时间点仅供体验。</p>
    <dl class="stats">
      <div><dt>候选视频</dt><dd>{{ report.candidates }}</dd></div>
      <div><dt>完成采集</dt><dd>{{ report.collected }}</dd></div>
      <div><dt>纳入报告</dt><dd>{{ report.used }}</dd></div>
      <div><dt>排除广告</dt><dd>{{ report.excluded.length }}</dd></div>
    </dl>
    <p class="coverage">无字幕 {{ report.noSubtitles }} · 未采集 {{ report.unavailable }} · 判定失败 {{ report.unreviewed }}</p>
    <ul v-if="report.warnings.length" class="warning">
      <li v-for="warning in report.warnings" :key="warning">{{ warning }}</li>
    </ul>
    <section aria-labelledby="findings">
      <h2 id="findings">研究发现</h2>
      <p class="overview">{{ report.overview }}</p>
      <ol v-if="report.findings.length" class="findings">
        <li v-for="(finding, index) in report.findings" :key="index">
          <p><strong v-if="finding.category && finding.category !== '观点'" class="category">{{ finding.category }}</strong>{{ finding.text }}</p>
          <SourceList :sources="finding.sources" />
        </li>
      </ol>
    </section>
    <details v-if="report.excluded.length" class="excluded">
      <summary>排除的视频（{{ report.excluded.length }}）</summary>
      <div v-for="video in report.excluded" :key="video.source.id" class="excluded-item">
        <strong>{{ video.title }}</strong>
        <p>{{ video.reason }}</p>
        <SourceList :sources="[video.source]" />
      </div>
    </details>
    <FollowupPanel v-if="report.used > 0" :task-id="taskId" :demo="report.demo" />
    <p v-if="!report.demo" class="coverage">内容来自 B 站用户分享，核对原视频后再使用报告中的观点。</p>
  </div>
</template>
