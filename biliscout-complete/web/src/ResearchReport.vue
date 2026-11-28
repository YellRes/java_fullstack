<script setup lang="ts">
import { computed } from 'vue'
import type { ProductMention, Report } from './research'
import FollowupPanel from './FollowupPanel.vue'
import SourceList from './SourceList.vue'

const props = defineProps<{ report: Report; taskId: number }>()

function productName({ brand, product }: ProductMention) {
  if (brand && product.toLowerCase().startsWith(brand.toLowerCase())) return product
  return [brand, product].filter(Boolean).join(' · ')
}

// 旧报告没有来源数，退回显示反馈条数
function sourceSummary(product: ProductMention) {
  if (product.videoSources == null && product.commentSources == null) return `${product.feedbackCount} 条反馈`
  const parts = []
  if (product.videoSources) parts.push(`${product.videoSources} 个视频`)
  if (product.commentSources) parts.push(`${product.commentSources} 条评论`)
  return parts.length ? `来自 ${parts.join('、')}` : '没有试用反馈'
}

// 旧报告按反馈句数计分，没有来源数，说明文字要按旧口径显示
const bySources = computed(() => props.report.products?.some(p => p.videoSources != null || p.commentSources != null) ?? false)
// 秒级时间戳 → 2026-05-28
function day(seconds: number) {
  return new Date(seconds * 1000).toLocaleDateString('sv-SE')
}

const ranked = computed(() => props.report.products?.filter(p => p.score != null) ?? [])
const unranked = computed(() => props.report.products?.filter(p => p.score == null) ?? [])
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
    <p v-if="report.publishedAfter" class="coverage">只看 {{ day(report.publishedAfter) }} 之后发布的视频</p>
    <p class="coverage"><template v-if="report.collectedComments != null">采集评论 {{ report.collectedComments }} 条 · </template>无字幕 {{ report.noSubtitles }} · 未采集 {{ report.unavailable }} · 分析失败 {{ report.unreviewed }}</p>
    <ul v-if="report.warnings.length" class="warning">
      <li v-for="warning in report.warnings" :key="warning">{{ warning }}</li>
    </ul>
    <section v-if="report.products?.length" aria-labelledby="products">
      <h2 id="products">选购排名</h2>
      <p v-if="bySources" class="coverage">推荐值满分 100，按有好评和差评的独立来源数计算：一个视频算一个来源，一条评论算一个来源。来源越少，分数越接近 50；少于 2 个来源的不排名。同分时来源多的在前。</p>
      <p v-else class="coverage">推荐值满分 100，按原文中的正负试用反馈计算。反馈越少，分数越接近 50。同分并列。</p>
      <ul v-if="ranked.length" class="product-mentions">
        <li v-for="product in ranked" :key="JSON.stringify([product.brand, product.product])">
          <div class="product-heading">
            <h3>{{ productName(product) }}</h3>
            <p class="product-rating">
              <strong>第 {{ product.rank }} 名</strong> · 推荐值 {{ product.score }}/100 · {{ sourceSummary(product) }}
            </p>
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
      <p v-else class="coverage">{{ bySources ? '没有产品达到 2 个独立来源，暂不排名。' : '暂无可排名的产品。' }}</p>
      <details v-if="unranked.length" class="excluded">
        <summary>提到但证据不足（{{ unranked.length }}）</summary>
        <ul class="product-mentions">
          <li v-for="product in unranked" :key="JSON.stringify([product.brand, product.product])">
            <div class="product-heading">
              <h3>{{ productName(product) }}</h3>
              <p class="product-rating">{{ sourceSummary(product) }}</p>
            </div>
            <ul v-if="product.reasons?.length" class="product-reasons" aria-label="反馈摘录">
              <li v-for="reason in product.reasons" :key="reason.source.id + reason.positive + reason.quote">
                <strong>{{ reason.positive ? '好评' : '差评' }}</strong>
                <q>{{ reason.quote }}</q>
                <a v-if="reason.source.url" :href="reason.source.url" target="_blank" rel="noopener noreferrer">出处 ↗</a>
              </li>
            </ul>
            <SourceList :sources="product.sources" />
          </li>
        </ul>
      </details>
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
