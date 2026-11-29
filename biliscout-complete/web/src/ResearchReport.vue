<script setup lang="ts">
import { computed } from 'vue'
import { Badge } from '@/components/ui/badge'
import { Card, CardContent } from '@/components/ui/card'
import { productName, type ProductMention, type Report } from './research'
import FollowupPanel from './FollowupPanel.vue'
import SourceList from './SourceList.vue'

const props = defineProps<{ report: Report; taskId: number }>()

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
const overview = computed(() => props.report.overview === '根据纳入的视频整理出以下观察。'
  ? '这份历史报告可查看下方的原始发现。如需总体分析，可以用同一问题重新研究。'
  : props.report.overview)
const stats = computed(() => [
  ['候选视频', props.report.candidates],
  ['完成采集', props.report.collected],
  ['纳入报告', props.report.used],
  ['排除广告', props.report.excluded.length],
])
</script>

<template>
  <div class="mt-6">
    <p v-if="report.demo" class="rounded-lg border border-primary/15 bg-accent px-3 py-2 text-sm text-accent-foreground">此报告由虚构演示材料生成，来源标题和时间点仅供体验。</p>
    <section class="rounded-xl border border-primary/20 bg-accent p-4 text-accent-foreground sm:p-5" aria-labelledby="report-analysis">
      <h2 id="report-analysis" class="text-lg font-semibold">总体分析</h2>
      <p class="mt-2 whitespace-pre-line leading-relaxed">{{ report.conclusion?.text || overview }}</p>
      <SourceList v-if="report.conclusion?.sources.length" :sources="report.conclusion.sources" />
    </section>
    <section v-if="report.comparison?.length" class="mt-8" aria-labelledby="report-comparison">
      <h2 id="report-comparison" class="text-xl font-semibold tracking-tight">型号对比</h2>
      <ul class="mt-3 grid gap-3 sm:grid-cols-2">
        <li v-for="item in report.comparison" :key="item.name" class="min-w-0">
          <Card class="h-full shadow-sm">
            <CardContent>
              <h3 class="text-base font-semibold">{{ item.name }}</h3>
              <template v-if="item.assessment">
                <p class="mt-2 text-sm leading-relaxed">{{ item.assessment.text }}</p>
                <SourceList :sources="item.assessment.sources" />
              </template>
              <p v-else class="mt-2 text-sm text-muted-foreground">暂缺可核验的该型号反馈。</p>
            </CardContent>
          </Card>
        </li>
      </ul>
    </section>
    <section v-if="report.products?.length" class="mt-8" aria-labelledby="products">
      <h2 id="products" class="text-xl font-semibold tracking-tight">{{ ranked.length ? '选购排名' : '产品反馈' }}</h2>
      <details v-if="ranked.length" class="mt-2 text-sm text-muted-foreground">
        <summary class="cursor-pointer max-sm:min-h-11 max-sm:py-3">推荐值怎么算</summary>
        <p v-if="bySources" class="mt-1">推荐值满分 100，按独立试用反馈计算。每个视频或每条评论各算一个来源。少于 2 个来源的产品暂不排名。同分时来源多的在前。</p>
        <p v-else class="mt-1">推荐值满分 100，按原文中的正负试用反馈计算。反馈越少，分数越接近 50。同分并列。</p>
      </details>
      <ul v-if="ranked.length" class="mt-4 space-y-3">
        <li v-for="product in ranked" :key="JSON.stringify([product.brand, product.product])">
          <Card class="shadow-sm">
            <CardContent>
              <div class="flex min-w-0 flex-wrap items-baseline justify-between gap-2">
                <h3 class="min-w-0 text-base font-semibold [overflow-wrap:anywhere] max-sm:basis-full">{{ productName(product) }}</h3>
                <p class="flex flex-wrap items-baseline gap-x-2 gap-y-1 text-sm tabular-nums text-muted-foreground">
                  <strong class="text-primary">第 {{ product.rank }} 名</strong>
                  <span>推荐值 {{ product.score }}/100</span>
                  <span class="max-sm:basis-full">{{ sourceSummary(product) }}</span>
                </p>
              </div>
              <ul v-if="product.reasons?.length" class="mt-3 space-y-2 text-sm" aria-label="评分理由">
                <li v-for="reason in product.reasons" :key="reason.source.id + reason.positive + reason.quote" class="flex flex-wrap items-baseline gap-x-2 gap-y-1 max-sm:grid max-sm:grid-cols-[minmax(0,1fr)_auto] max-sm:items-start">
                  <Badge class="max-sm:col-span-2 max-sm:justify-self-start" :variant="reason.positive ? 'secondary' : 'destructive'">{{ reason.positive ? '加分理由' : '减分理由' }}</Badge>
                  <q class="min-w-0 [overflow-wrap:anywhere] max-sm:pt-2.5">{{ reason.quote }}</q>
                  <a v-if="reason.source.url" class="inline-flex items-center whitespace-nowrap text-primary underline-offset-2 hover:underline max-sm:min-h-11 max-sm:px-2" :href="reason.source.url" target="_blank" rel="noopener noreferrer">出处 ↗</a>
                </li>
              </ul>
              <SourceList :sources="product.sources" />
            </CardContent>
          </Card>
        </li>
      </ul>
      <p v-else class="mt-3 text-sm text-muted-foreground">{{ report.comparison?.length ? '每个对比型号都达到 2 个独立试用反馈来源后才会排名。' : bySources ? '没有产品达到 2 个独立来源，暂不排名。' : '暂无可排名的产品。' }}</p>
      <details v-if="unranked.length" class="mt-4 rounded-xl bg-card shadow-sm ring-1 ring-foreground/10">
        <summary class="px-4 py-3 text-sm font-medium">提到但证据不足（{{ unranked.length }}）</summary>
        <ul class="divide-y divide-border px-4">
          <li v-for="product in unranked" :key="JSON.stringify([product.brand, product.product])" class="py-3">
            <div class="flex flex-wrap items-baseline justify-between gap-2">
              <h3 class="min-w-0 text-base font-semibold [overflow-wrap:anywhere]">{{ productName(product) }}</h3>
              <p class="text-sm text-muted-foreground">{{ sourceSummary(product) }}</p>
            </div>
            <ul v-if="product.reasons?.length" class="mt-2 space-y-2 text-sm" aria-label="反馈摘录">
              <li v-for="reason in product.reasons" :key="reason.source.id + reason.positive + reason.quote" class="flex flex-wrap items-baseline gap-x-2 gap-y-1 max-sm:grid max-sm:grid-cols-[minmax(0,1fr)_auto] max-sm:items-start">
                <Badge class="max-sm:col-span-2 max-sm:justify-self-start" :variant="reason.positive ? 'secondary' : 'destructive'">{{ reason.positive ? '好评' : '差评' }}</Badge>
                <q class="min-w-0 [overflow-wrap:anywhere] max-sm:pt-2.5">{{ reason.quote }}</q>
                <a v-if="reason.source.url" class="inline-flex items-center whitespace-nowrap text-primary underline-offset-2 hover:underline max-sm:min-h-11 max-sm:px-2" :href="reason.source.url" target="_blank" rel="noopener noreferrer">出处 ↗</a>
              </li>
            </ul>
            <SourceList :sources="product.sources" />
          </li>
        </ul>
      </details>
    </section>
    <section v-if="report.relatedReviews?.length" class="mt-8" aria-labelledby="related-reviews">
      <h2 id="related-reviews" class="text-xl font-semibold tracking-tight">相关评测</h2>
      <p class="mt-2 text-sm text-muted-foreground">按视频标题匹配，可打开原视频查看实测。</p>
      <SourceList :sources="report.relatedReviews" fallback-label="标题匹配" />
    </section>
    <section v-if="report.findings.length" class="mt-8" aria-labelledby="findings">
      <h2 id="findings" class="text-xl font-semibold tracking-tight">研究发现</h2>
      <ol class="mt-4 space-y-3">
        <li v-for="(finding, index) in report.findings" :key="index">
          <Card class="shadow-sm">
            <CardContent>
              <p>
                <Badge v-if="finding.category && finding.category !== '观点'" variant="outline" class="mr-2">{{ finding.category }}</Badge>
                {{ finding.text }}
              </p>
              <SourceList :sources="finding.sources" />
            </CardContent>
          </Card>
        </li>
      </ol>
    </section>
    <details class="mt-8 rounded-xl bg-card shadow-sm ring-1 ring-foreground/10">
      <summary class="px-4 py-3 text-sm font-medium">
        采集详情 · {{ report.collected }} 个视频<template v-if="report.collectedComments != null"> · {{ report.collectedComments }} 条评论</template>
      </summary>
      <div class="border-t border-border px-4 pb-4">
        <dl class="mt-4 grid grid-cols-2 gap-3 sm:grid-cols-4">
          <Card v-for="[label, value] in stats" :key="label" size="sm">
            <CardContent>
              <dt class="text-xs text-muted-foreground">{{ label }}</dt>
              <dd class="mt-1 text-xl font-semibold tabular-nums">{{ value }}</dd>
            </CardContent>
          </Card>
        </dl>
        <p v-if="!report.demo" class="mt-3 text-sm text-muted-foreground">
          {{ report.publishedAfter ? `只看 ${day(report.publishedAfter)} 之后发布的视频` : '不限视频发布时间' }}
        </p>
        <p v-if="report.keywords.length" class="mt-2 text-sm text-muted-foreground">
          搜索关键词：{{ report.keywords.join('、') }}
        </p>
        <p class="mt-2 text-sm text-muted-foreground">无字幕 {{ report.noSubtitles }} · 未采集 {{ report.unavailable }} · 分析失败 {{ report.unreviewed }}</p>
        <ul v-if="report.warnings.length" class="mt-3 list-disc rounded-lg border border-amber-200 bg-amber-50 px-8 py-2 text-sm text-amber-950">
          <li v-for="warning in report.warnings" :key="warning">{{ warning }}</li>
        </ul>
      </div>
    </details>
    <details v-if="report.excluded.length" class="mt-6 rounded-xl bg-card shadow-sm ring-1 ring-foreground/10">
      <summary class="px-4 py-3 text-sm font-medium">排除的视频（{{ report.excluded.length }}）</summary>
      <div v-for="video in report.excluded" :key="video.source.id" class="border-t border-border px-4 py-3">
        <strong>{{ video.title }}</strong>
        <p class="mt-1 text-sm text-muted-foreground">{{ video.reason }}</p>
        <SourceList :sources="[video.source]" />
      </div>
    </details>
    <FollowupPanel v-if="report.used > 0" :task-id="taskId" :demo="report.demo" />
    <p v-if="!report.demo" class="mt-4 text-sm text-muted-foreground">内容来自 B 站用户分享，核对原视频后再使用报告中的观点。</p>
  </div>
</template>
