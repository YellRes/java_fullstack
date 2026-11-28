<script setup lang="ts">
import type { ProductMention, Report } from './research'
import FollowupPanel from './FollowupPanel.vue'
import SourceList from './SourceList.vue'

defineProps<{ report: Report; taskId: number }>()

function productName({ brand, product }: ProductMention) {
  if (brand && product.toLowerCase().startsWith(brand.toLowerCase())) return product
  return [brand, product].filter(Boolean).join(' · ')
}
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
    <p class="coverage"><template v-if="report.collectedComments != null">采集评论 {{ report.collectedComments }} 条 · </template>无字幕 {{ report.noSubtitles }} · 未采集 {{ report.unavailable }} · 分析失败 {{ report.unreviewed }}</p>
    <ul v-if="report.warnings.length" class="warning">
      <li v-for="warning in report.warnings" :key="warning">{{ warning }}</li>
    </ul>
    <section v-if="report.products?.length" aria-labelledby="products">
      <h2 id="products">选购排名</h2>
      <p class="coverage">推荐值满分 100，按原文中的正负试用反馈计算。反馈越少，分数越接近 50。同分并列。</p>
      <ul class="product-mentions">
        <li v-for="product in report.products" :key="JSON.stringify([product.brand, product.product])">
          <div class="product-heading">
            <h3>{{ productName(product) }}</h3>
            <p v-if="product.score != null" class="product-rating">
              <strong>第 {{ product.rank }} 名</strong> · 推荐值 {{ product.score }}/100 · {{ product.feedbackCount }} 条反馈
            </p>
            <p v-else class="product-rating">试用反馈不足</p>
          </div>
          <ul v-if="product.reasons?.length" class="product-reasons" aria-label="评分理由">
            <li v-for="reason in product.reasons" :key="reason.source.id + reason.positive + reason.quote">
              <strong>{{ reason.positive ? '加分理由' : '减分理由' }}</strong>
              <q>{{ reason.quote }}</q>
              <a v-if="reason.source.url" :href="reason.source.url" target="_blank" rel="noopener noreferrer">出处 ↗</a>
            </li>
          </ul>
          <SourceList :sources="product.sources" />
        </li>
      </ul>
    </section>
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
