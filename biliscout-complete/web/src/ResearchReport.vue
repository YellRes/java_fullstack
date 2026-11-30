<script setup lang="ts">
import { computed } from 'vue'
import { Minus, Plus } from '@lucide/vue'
import { Badge } from '@/components/ui/badge'
import { productName, type ProductMention, type Report } from './research'
import FollowupPanel from './FollowupPanel.vue'
import ScoreMeter from './ScoreMeter.vue'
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
  <div class="mt-6 flex flex-col gap-10">
    <div class="flex flex-col gap-4">
      <p v-if="report.demo" class="rounded-lg border border-dashed border-border px-3 py-2 text-sm text-muted-foreground">这份报告用的是虚构演示材料，来源标题和时间点只供体验。</p>
      <section class="rounded-2xl border border-border bg-muted/50 px-5 py-5 sm:px-6" aria-labelledby="report-analysis">
        <h2 id="report-analysis" class="eyebrow">结论</h2>
        <p class="mt-2 max-w-[65ch] text-lg leading-relaxed whitespace-pre-line text-foreground sm:text-[1.3125rem] sm:leading-[1.6]">{{ report.conclusion?.text || overview }}</p>
        <SourceList v-if="report.conclusion?.sources.length" :sources="report.conclusion.sources" />
      </section>
    </div>

    <section v-if="report.comparison?.length" aria-labelledby="report-comparison">
      <h2 id="report-comparison" class="text-xl font-semibold tracking-tight">型号对比</h2>
      <ul class="mt-4 grid gap-3 sm:grid-cols-2">
        <li v-for="item in report.comparison" :key="item.name" class="min-w-0 rounded-2xl border border-border bg-card p-4">
          <h3 class="text-base font-semibold">{{ item.name }}</h3>
          <template v-if="item.assessment">
            <p class="mt-2 text-sm leading-relaxed">{{ item.assessment.text }}</p>
            <SourceList :sources="item.assessment.sources" />
          </template>
          <p v-else class="mt-2 text-sm text-muted-foreground">暂缺可核验的该型号反馈。</p>
        </li>
      </ul>
    </section>

    <section v-if="report.products?.length" aria-labelledby="products">
      <div class="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1">
        <h2 id="products" class="text-xl font-semibold tracking-tight">{{ ranked.length ? '选购排名' : '产品反馈' }}</h2>
        <details v-if="ranked.length" class="text-sm text-muted-foreground">
          <summary class="max-sm:min-h-11">推荐值怎么算</summary>
          <p v-if="bySources" class="mt-2 max-w-[60ch]">满分 100，按独立试用反馈计算：每个视频或每条评论各算一个来源。少于 2 个来源的产品暂不排名，同分时来源多的在前。</p>
          <p v-else class="mt-2 max-w-[60ch]">满分 100，按原文里的正负试用反馈计算。反馈越少，分数越接近 50，同分并列。</p>
        </details>
      </div>
      <ol v-if="ranked.length" class="mt-4 flex flex-col gap-3">
        <li v-for="product in ranked" :key="JSON.stringify([product.brand, product.product])" class="rounded-2xl border border-border bg-card p-4 sm:p-5">
          <div class="grid grid-cols-[auto_minmax(0,1fr)_auto] items-start gap-x-4">
            <span class="font-mono text-3xl leading-none font-medium text-muted-foreground/60 tabular-nums" :class="{ '!text-primary': product.rank === 1 }"><span class="sr-only">第</span>{{ product.rank }}<span class="sr-only">名</span></span>
            <div class="min-w-0">
              <h3 class="text-base leading-snug font-semibold [overflow-wrap:anywhere] sm:text-lg">{{ productName(product) }}</h3>
              <p class="mt-0.5 text-sm text-muted-foreground">{{ sourceSummary(product) }}</p>
            </div>
            <p class="text-right font-mono leading-none tabular-nums">
              <span class="text-3xl font-semibold" :class="{ 'text-primary': product.rank === 1 }">{{ product.score }}</span><span class="text-xs text-muted-foreground">/100</span>
            </p>
          </div>
          <ScoreMeter class="mt-3" :score="product.score ?? 0" :leader="product.rank === 1" />
          <ul v-if="product.reasons?.length" class="mt-3 flex flex-col gap-2 text-sm" aria-label="评分理由">
            <li v-for="reason in product.reasons" :key="reason.source.id + reason.positive + reason.quote" class="grid grid-cols-[auto_minmax(0,1fr)] gap-x-2.5">
              <span
                class="mt-0.5 grid size-5 place-items-center rounded-full"
                :class="reason.positive ? 'bg-good-soft text-good' : 'bg-destructive/12 text-destructive'"
              >
                <span class="sr-only">{{ reason.positive ? '加分理由' : '减分理由' }}</span>
                <Plus v-if="reason.positive" class="size-3" stroke-width="3" aria-hidden="true" />
                <Minus v-else class="size-3" stroke-width="3" aria-hidden="true" />
              </span>
              <p class="leading-relaxed [overflow-wrap:anywhere]">
                “{{ reason.quote }}”
                <a v-if="reason.source.url" class="ml-1 inline-flex items-center whitespace-nowrap text-primary underline-offset-4 hover:underline max-sm:min-h-11" :href="reason.source.url" target="_blank" rel="noopener noreferrer">出处 ↗</a>
              </p>
            </li>
          </ul>
          <SourceList :sources="product.sources" />
        </li>
      </ol>
      <p v-else class="mt-3 text-sm text-muted-foreground">{{ report.comparison?.length ? '每个对比型号都达到 2 个独立试用反馈来源后才会排名。' : bySources ? '没有产品达到 2 个独立来源，暂不排名。' : '暂无可排名的产品。' }}</p>
      <details v-if="unranked.length" class="mt-4 rounded-2xl border border-border bg-card">
        <summary class="px-4 py-3 text-sm font-medium">提到了但证据不足（{{ unranked.length }}）</summary>
        <ul class="divide-y divide-border border-t border-border px-4">
          <li v-for="product in unranked" :key="JSON.stringify([product.brand, product.product])" class="py-3">
            <div class="flex flex-wrap items-baseline justify-between gap-2">
              <h3 class="min-w-0 text-base font-semibold [overflow-wrap:anywhere]">{{ productName(product) }}</h3>
              <p class="text-sm text-muted-foreground">{{ sourceSummary(product) }}</p>
            </div>
            <ul v-if="product.reasons?.length" class="mt-2 flex flex-col gap-2 text-sm" aria-label="反馈摘录">
              <li v-for="reason in product.reasons" :key="reason.source.id + reason.positive + reason.quote" class="grid grid-cols-[auto_minmax(0,1fr)] gap-x-2.5">
                <span
                  class="mt-0.5 grid size-5 place-items-center rounded-full"
                  :class="reason.positive ? 'bg-good-soft text-good' : 'bg-destructive/12 text-destructive'"
                >
                  <span class="sr-only">{{ reason.positive ? '好评' : '差评' }}</span>
                  <Plus v-if="reason.positive" class="size-3" stroke-width="3" aria-hidden="true" />
                  <Minus v-else class="size-3" stroke-width="3" aria-hidden="true" />
                </span>
                <p class="leading-relaxed [overflow-wrap:anywhere]">
                  “{{ reason.quote }}”
                  <a v-if="reason.source.url" class="ml-1 inline-flex items-center whitespace-nowrap text-primary underline-offset-4 hover:underline max-sm:min-h-11" :href="reason.source.url" target="_blank" rel="noopener noreferrer">出处 ↗</a>
                </p>
              </li>
            </ul>
            <SourceList :sources="product.sources" />
          </li>
        </ul>
      </details>
    </section>

    <section v-if="report.relatedReviews?.length" aria-labelledby="related-reviews">
      <h2 id="related-reviews" class="text-xl font-semibold tracking-tight">相关评测</h2>
      <p class="mt-1 text-sm text-muted-foreground">按视频标题匹配，可以打开原视频看实测。</p>
      <SourceList :sources="report.relatedReviews" fallback-label="标题匹配" />
    </section>

    <section v-if="report.findings.length" aria-labelledby="findings">
      <h2 id="findings" class="text-xl font-semibold tracking-tight">研究发现</h2>
      <ul class="mt-3 divide-y divide-border">
        <li v-for="(finding, index) in report.findings" :key="index" class="py-4 first:pt-1">
          <p class="max-w-[65ch] leading-relaxed">
            <Badge v-if="finding.category && finding.category !== '观点'" variant="outline" class="mr-2 align-[0.1em]">{{ finding.category }}</Badge>
            {{ finding.text }}
          </p>
          <SourceList :sources="finding.sources" />
        </li>
      </ul>
    </section>

    <div class="flex flex-col gap-3">
      <details class="rounded-2xl border border-border bg-card">
        <summary class="px-4 py-3 text-sm font-medium">
          采集详情
          <span class="ml-auto font-normal text-muted-foreground tabular-nums">{{ report.collected }} 个视频<template v-if="report.collectedComments != null">，{{ report.collectedComments }} 条评论</template></span>
        </summary>
        <div class="border-t border-border px-4 pb-4">
          <dl class="mt-4 grid grid-cols-2 gap-y-3 sm:grid-cols-4">
            <div v-for="[label, value] in stats" :key="label" class="border-l border-border pl-3">
              <dt class="text-xs text-muted-foreground">{{ label }}</dt>
              <dd class="mt-0.5 text-2xl font-semibold tabular-nums">{{ value }}</dd>
            </div>
          </dl>
          <p v-if="!report.demo" class="mt-4 text-sm text-muted-foreground">
            {{ report.publishedAfter ? `只看 ${day(report.publishedAfter)} 之后发布的视频` : '不限视频发布时间' }}
          </p>
          <p v-if="report.keywords.length" class="mt-2 text-sm text-muted-foreground">
            搜索关键词：{{ report.keywords.join('、') }}
          </p>
          <p class="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-sm text-muted-foreground tabular-nums">
            <span>无字幕 {{ report.noSubtitles }}</span>
            <span>未采集 {{ report.unavailable }}</span>
            <span>分析失败 {{ report.unreviewed }}</span>
          </p>
          <ul v-if="report.warnings.length" class="mt-3 list-disc rounded-lg notice-warn px-8 py-2 text-sm">
            <li v-for="warning in report.warnings" :key="warning">{{ warning }}</li>
          </ul>
        </div>
      </details>
      <details v-if="report.excluded.length" class="rounded-2xl border border-border bg-card">
        <summary class="px-4 py-3 text-sm font-medium">排除的视频（{{ report.excluded.length }}）</summary>
        <div v-for="video in report.excluded" :key="video.source.id" class="border-t border-border px-4 py-3">
          <strong class="text-sm">{{ video.title }}</strong>
          <p class="mt-1 text-sm text-muted-foreground">{{ video.reason }}</p>
          <SourceList :sources="[video.source]" />
        </div>
      </details>
    </div>

    <FollowupPanel v-if="report.used > 0" :task-id="taskId" :demo="report.demo" />
    <p v-if="!report.demo" class="-mt-6 text-sm text-muted-foreground">内容来自 B 站用户分享，用之前请点开原视频核对。</p>
  </div>
</template>
