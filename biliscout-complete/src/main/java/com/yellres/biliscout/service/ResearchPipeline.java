package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.TaskStatus;
import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.repository.ResearchStore;
import com.yellres.biliscout.service.ResearchData.*;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class ResearchPipeline {
    private static final Logger log = LoggerFactory.getLogger(ResearchPipeline.class);
    private static final int VIDEO_LIMIT = 30;
    private static final int COMMENT_ANALYSIS_LIMIT = 24;
    // The compact request has the same evidence and returns the same validated Card as v7.
    private static final String COMMENT_CACHE_VERSION = "comment_analysis-v7";
    private static final int MAX_SEARCH_PAGES = 4;
    private final ResearchStore store;
    private final VideoService videos;
    private final VideoCollector collector;
    private final AiGateway ai;
    private final VectorIndex vectors;
    private final ObjectMapper json;
    private final StringRedisTemplate redis;
    private final boolean redisEnabled;
    private final boolean demo;
    private final ExecutorService analysts = Executors.newFixedThreadPool(3);

    public ResearchPipeline(ResearchStore store, VideoService videos, VideoCollector collector, AiGateway ai,
                            VectorIndex vectors, ObjectMapper json, StringRedisTemplate redis,
                            @Value("${scout.redis}") boolean redisEnabled, @Value("${scout.demo}") boolean demo) {
        this.store = store;
        this.videos = videos;
        this.collector = collector;
        this.ai = ai;
        this.vectors = vectors;
        this.json = json;
        this.redis = redis;
        this.redisEnabled = redisEnabled;
        this.demo = demo;
    }

    public boolean demo() { return demo; }
    public boolean ready() { return demo || ai.configured(); }

    private record Work(Video video, List<Passage> passages, CompletableFuture<Optional<Card>> card) {}
    private record AnalysisPlan(List<String> targets, String topic, boolean recommendations,
                                List<String> requiredContext, List<String> suggestedKeywords) {}
    private record CommentEvidence(String id, String text) {}
    private record CommentInput(String question, String topic, String title, List<CommentEvidence> passages,
                                List<String> comparisonTargets, List<String> requiredContext) {}

    public void run(long task, String question, int recentDays) {
        try {
            produceReport(task, question, recentDays);
        } catch (BilibiliApiException e) {
            store.fail(task, e.getMessage());
        } catch (AiGateway.ConfigurationException e) {
            store.fail(task, "DeepSeek 拒绝了凭据，请检查 DEEPSEEK_API_KEY");
        } catch (RuntimeException e) {
            log.error("Research task {} failed ({})", task, e.getClass().getSimpleName());
            store.fail(task, "无法生成报告，请检查服务配置后重新提交");
        }
    }

    private void produceReport(long task, String question, int recentDays) {
        var warnings = new ArrayList<String>();
        store.stage(task, TaskStatus.REWRITING_QUERY, "识别问题主题");
        AnalysisPlan plan = analysisPlan(task, question, warnings);
        store.stage(task, TaskStatus.SEARCHING, demo ? "加载离线演示材料" : "搜索 B 站视频");
        var examples = demo ? DemoMaterial.forQuestion(question) : List.<DemoMaterial.Example>of();
        List<String> keywords = searchKeywords(question, plan);
        // 只看最近 recentDays 天发布的视频，0 表示不限
        long publishedAfter = demo || recentDays <= 0 ? 0
                : System.currentTimeMillis() / 1000 - recentDays * 86_400L;
        List<Video> candidates = demo ? examples.stream().map(DemoMaterial.Example::video).toList()
                : search(keywords, plan, publishedAfter, warnings);
        List<Work> work = new ArrayList<>();
        int noSubtitles = 0;
        int unavailable = 0;
        int collected = 0;
        int collectedComments = 0;
        int incompleteCommentVideos = 0;
        for (int i = 0; i < candidates.size(); i++) {
            Video video = candidates.get(i);
            store.stage(task, TaskStatus.COLLECTING, "已处理 " + i + " / " + candidates.size() + " 个候选视频");
            Material material;
            try {
                if (demo) {
                    videos.save(video);
                    material = examples.get(i).material();
                } else {
                    material = collector.collect(video.getBvid());
                }
                store.saveMaterial(video.getBvid(), material);
                collected++;
                collectedComments += material.comments().size();
                if (material.commentPagesIncomplete()) incompleteCommentVideos++;
            } catch (BilibiliApiException e) {
                if (e.code() == 412) {
                    if (collected == 0) throw e;
                    warnings.add("B 站限制访问，已停止采集。以下报告来自此前已取得的材料。");
                    unavailable += candidates.size() - i;
                    break;
                }
                unavailable++;
                continue;
            }
            var passages = chunk(video, material.cues());
            if (passages.isEmpty()) {
                noSubtitles++;
            }
            var evidence = !demo && passages.isEmpty() ? commentPassages(video, material.comments()) : passages;
            if (evidence.isEmpty()) continue;
            boolean adDemo = demo && examples.get(i).ad();
            CompletableFuture<Optional<Card>> result = CompletableFuture.supplyAsync(() -> {
                try {
                    return Optional.of(demo ? demoCard(evidence, adDemo)
                            : analyze(task, question, evidence, material.comments(), plan));
                } catch (RuntimeException e) {
                    log.warn("Could not analyze {} ({})", video.getBvid(), e.getClass().getSimpleName());
                    return Optional.empty();
                }
            }, analysts);
            work.add(new Work(video, evidence, result));
        }
        if (incompleteCommentVideos > 0) {
            warnings.add(incompleteCommentVideos + " 个视频的评论分页提前中止，已保留采到的评论。");
        }
        store.stage(task, TaskStatus.JUDGING_ADS, "正在整理已采集材料中的观点");
        List<Excluded> excluded = new ArrayList<>();
        List<Note> notes = new ArrayList<>();
        List<ProductEvidence> products = new ArrayList<>();
        Map<String, Passage> eligible = new LinkedHashMap<>();
        int unreviewed = 0;
        for (Work item : work) {
            Optional<Card> result = item.card().join();
            if (result.isEmpty()) {
                unreviewed++;
                continue;
            }
            Card card = result.get();
            if (card.ad()) {
                var passage = item.passages().stream().filter(p -> p.id().equals(card.evidence())).findFirst().orElseThrow();
                excluded.add(new Excluded(item.video().getTitle(), card.reason(), passage.source(demo)));
                continue;
            }
            if (!card.notes().isEmpty() || !card.products().isEmpty()) {
                item.passages().forEach(p -> eligible.put(p.id(), p));
                notes.addAll(card.notes());
                products.addAll(card.products());
            }
        }
        if (unreviewed > 0) warnings.add("部分视频的 AI 分析失败，已从报告和追问材料中排除。");
        List<Source> relatedReviews = plan.recommendations() ? candidates.stream()
                .filter(video -> ReportSummary.isRelatedReview(video.getTitle(), plan.topic(), plan.requiredContext()))
                .filter(video -> excluded.stream().noneMatch(item -> item.source().id().startsWith(video.getBvid() + "-")))
                .limit(6)
                .map(video -> new Source(video.getBvid(), video.getTitle(), null,
                        "https://www.bilibili.com/video/" + video.getBvid() + "/", null)).toList() : List.of();

        store.stage(task, TaskStatus.SUMMARIZING, "生成附有来源的报告");
        if (!plan.targets().isEmpty()) {
            products.removeIf(product -> !ReportSummary.requestedProduct(product, plan.targets()));
        }
        Map<String, List<String>> sourcesByTarget = ReportSummary.sourcesByTarget(plan.targets(), notes, eligible);
        List<Note> relevant = ReportSummary.relevantNotes(notes, sourcesByTarget);
        List<Note> findings = relevant;
        Claim conclusion = null;
        List<Comparison> comparison = ReportSummary.comparisons(sourcesByTarget, json.createArrayNode(), relevant, eligible);
        var citedIds = new HashSet<String>();
        relevant.forEach(note -> citedIds.addAll(note.ids()));
        products.forEach(product -> citedIds.addAll(product.ids()));
        var passagesForFollowup = eligible.values().stream().filter(p -> citedIds.contains(p.id())).toList();
        int used = (int) passagesForFollowup.stream().map(Passage::bvid).distinct().count();
        boolean hasComments = passagesForFollowup.stream().anyMatch(Passage::fromComment);
        String overview = !work.isEmpty() && unreviewed == work.size()
                ? "已采集到可分析的材料，但模型分析全部失败，暂时无法生成结论。"
                : relevant.isEmpty() ? "本次没有取得足以回答原问题的材料。"
                : "已有带出处的研究发现，暂未生成可核验的总体结论。";
        if (hasComments) warnings.add("标记为评论的来源是网友反馈。视频广告判定使用字幕证据。");
        if (demo && !relevant.isEmpty()) {
            overview = "演示材料展示了下方的研究发现和来源。";
        } else if (plan.recommendations() && products.isEmpty() && (work.isEmpty() || unreviewed < work.size())) {
            overview = "本次没有找到符合问题条件、且有实际使用反馈的具体型号，暂无法给出推荐。";
        } else if (!plan.recommendations() && !relevant.isEmpty()) {
            try {
                JsonNode summary = ai.ask(task, "summary", """
                        围绕 question 写可直接回答原问题的总体结论，用一至两句话给出有条件的建议或说明证据局限。
                        每条发现都要回答原问题中的主题。价格相近、用途相似或偶然出现的其他对象不算相关证据。
                        返回 {"conclusion":{"text":"总体结论","ids":["原观点引用ID"]},
                        "comparison":[{"name":"对比对象原名","text":"这个型号的证据摘要","ids":["该型号的引用ID"]}],
                        "findings":[{"text":"摘要","ids":["原观点引用ID"],"category":"观点"}]}。
                        sourcesByTarget 非空时，逐个评估给出的对比对象，name 必须原样照抄。每个对象只能引用分配给它的 ID。
                        缺少一侧证据时不要推荐赢家。总体结论同时引用对比双方的证据。没有明确对象时 comparison 返回空数组。
                        findings 最多 10 条，同一个视频针对同一主题的相近观点合并为一条，保留有依据的分歧。
                        category 只能为 观点、产品、分歧。每条结论必须有可核对的 ids，无法回答时可省略 conclusion。
                        ID 中包含 -c- 的材料来自网友评论。用「有评论提到」归属相关经验，保留分歧，不将评论当成视频陈述或已验证事实。
                        """, Map.of("question", question, "notes", relevant, "sourcesByTarget", sourcesByTarget));
                var allowed = new HashSet<String>();
                relevant.forEach(note -> allowed.addAll(note.ids()));
                comparison = ReportSummary.comparisons(sourcesByTarget, summary.path("comparison"), relevant, eligible);
                conclusion = parseNote(summary.path("conclusion"), allowed)
                        .filter(note -> sourcesByTarget.values().stream()
                                .allMatch(ids -> !Collections.disjoint(ids, note.ids())))
                        .map(note -> claim(note, eligible, false)).orElse(null);
                List<Note> merged = parseNotes(summary.path("findings"), allowed, 10);
                if (!merged.isEmpty()) findings = ReportSummary.relevantNotes(merged, sourcesByTarget);
                else if (conclusion == null) throw new IllegalStateException("汇总没有可核验的引用");
            } catch (RuntimeException e) {
                warnings.add("AI 汇总失败，报告保留逐视频观点及其出处。");
            }
        }
        List<String> missing = comparison.stream().filter(item -> item.assessment() == null)
                .map(Comparison::name).toList();
        if (!missing.isEmpty()) {
            conclusion = null;
            if (work.isEmpty() || unreviewed < work.size()) {
                overview = "现有材料不足以给出对比结论。缺少可核验的型号反馈：" + String.join("、", missing) + "。";
            }
        }
        if (conclusion != null) overview = conclusion.text();
        List<Claim> claims = findings.stream().limit(30).map(note -> claim(note, eligible, demo)).toList();
        List<ProductMention> mentions = productMentions(products, eligible, demo);
        List<ProductMention> scored = mentions.stream().filter(product -> product.score() != null).toList();
        if (plan.recommendations() && !mentions.isEmpty()) {
            overview = scored.isEmpty() ? "下方列出了有实际使用反馈的型号，目前独立来源不足，暂无法给出排名。"
                    : "下方按已核验的实际使用反馈列出型号，选购时可结合各款优缺点。";
        }
        if (plan.recommendations() && mentions.isEmpty() && (!relatedReviews.isEmpty() || !relevant.isEmpty())) {
            overview = "已找到可参考的选购资料。能核对到具体型号和使用条件的反馈还不足以给出推荐。";
        }
        if (!missing.isEmpty() || plan.targets().stream().anyMatch(target -> scored.stream()
                .noneMatch(product -> ReportSummary.sameProduct(product.brand(), product.product(), target)))) {
            mentions = mentions.stream().map(ProductMention::withoutRanking).toList();
        }
        if (!demo && !passagesForFollowup.isEmpty() && !ai.embeddingsConfigured()) {
            warnings.add("未配置向量服务，追问将使用关键词检索。");
        }
        store.complete(task, new Report(demo, overview, claims, excluded, candidates.size(), collected, noSubtitles,
                unavailable, unreviewed, used, keywords, warnings, mentions,
                collectedComments, publishedAfter > 0 ? publishedAfter : null, conclusion, comparison, relatedReviews),
                passagesForFollowup);
        if (!demo && ai.embeddingsConfigured() && !passagesForFollowup.isEmpty()) vectors.enqueue(task, passagesForFollowup);
    }

    private AnalysisPlan analysisPlan(long task, String question, List<String> warnings) {
        if (!demo) {
            try {
                var answer = ai.ask(task, "rewrite", """
                        识别原问题的主题和点名的对比对象，供后续搜索与判断视频和评论是否相关。
                        返回 topic、intent、requiredContext、modelMentions、comparisonTargets、keywords 六个字段。
                        topic 是原问题中连续出现的品类、型号或主题原词。取能代表主题的核心词，预算、价格和单独的用途描述不能作为 topic。
                        intent 为 recommendation 或 information。只有用户要推荐具体适用产品或型号时才用 recommendation。
                        使用方法、选购标准、优缺点解释和泛知识问题用 information。
                        requiredContext 是数组。仅列用户指定、并且需要在来源里核验的设备、操作系统或使用环境，照抄原词，最多 3 项。
                        例如「Mac 上好用的拓展坞」的 intent 为 recommendation，requiredContext 为 ["Mac"]。
                        keywords 是最多 3 条适合搜索评测的关键词。每条都必须带上 topic 和全部 requiredContext；预算可以和品类一起搜（例如「200元以内 机械键盘」），绝不能单独输出预算词。
                        modelMentions 仅列原问题明确提到的完整型号，最多三个。
                        只有原问题明确点名要对比的两个或三个对象时才填写 comparisonTargets。
                        对象名必须完整照抄原问题用词，保留品牌、数字和型号后缀。其他问题返回空数组。
                        """, Map.of("question", question));
                List<String> targets = ReportSummary.targets(answer.path("comparisonTargets"), answer.path("modelMentions"), question);
                if (!targets.isEmpty()) return new AnalysisPlan(targets, "", false, List.of(), List.of());
                boolean recommendations = ReportSummary.wantsRecommendations(question, answer.path("intent").asString(""));
                var requiredContext = new LinkedHashSet<String>();
                if (recommendations && answer.path("requiredContext").isArray()) {
                    for (JsonNode value : answer.path("requiredContext")) {
                        String term = value.asString("").strip();
                        if (ReportSummary.validTopic(term, question)) requiredContext.add(term);
                        if (requiredContext.size() == 3) break;
                    }
                }
                String topic = answer.path("topic").asString("").strip();
                if (!ReportSummary.validTopic(topic, question)) {
                    warnings.add("未能识别问题主题，已按完整问题分析材料。");
                    topic = "";
                }
                var suggested = new ArrayList<String>();
                if (answer.path("keywords").isArray()) {
                    for (JsonNode value : answer.path("keywords")) {
                        String kw = value.asString("").strip();
                        if (!kw.isBlank()) suggested.add(kw);
                    }
                }
                return new AnalysisPlan(List.of(), topic, recommendations, List.copyOf(requiredContext), List.copyOf(suggested));
            } catch (AiGateway.ConfigurationException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("Question analysis unavailable for task {}", task);
            }
            warnings.add("未能识别问题主题，已按完整问题分析材料。");
        }
        return new AnalysisPlan(List.of(), "", !demo && ReportSummary.wantsRecommendations(question, ""), List.of(), List.of());
    }

    private static List<String> searchKeywords(String question, AnalysisPlan plan) {
        if (!plan.recommendations() || plan.topic().isBlank()) {
            return List.of(question);
        }
        var keywords = new LinkedHashSet<String>();
        for (String kw : plan.suggestedKeywords()) {
            if (ReportSummary.validSearchKeyword(kw, plan.topic(), plan.requiredContext())) {
                keywords.add(kw);
            }
            if (keywords.size() == 2) break;
        }
        if (!plan.requiredContext().isEmpty()) {
            String context = String.join(" ", plan.requiredContext());
            String topic = plan.topic().replace("拓展坞", "扩展坞");
            keywords.add(context + " " + topic + " 评测");
            if (topic.contains("扩展坞")) {
                keywords.add(context + " " + topic.replace("扩展坞", "拓展坞") + " 横评");
            }
        } else {
            String budget = ReportSummary.extractBudget(question);
            if (!budget.isEmpty()) {
                String candidate = budget + " " + plan.topic();
                if (ReportSummary.validSearchKeyword(candidate, plan.topic(), plan.requiredContext())) {
                    keywords.add(candidate);
                }
            }
        }
        keywords.add(question);
        return keywords.stream().limit(4).toList();
    }

    private List<Video> search(List<String> keywords, AnalysisPlan plan, long publishedAfter, List<String> warnings) {
        var result = new LinkedHashMap<String, Video>();
        var stale = new HashSet<String>();
        boolean prioritizeReviews = keywords.size() > 1;
        long apiAfter = publishedAfter; // 传给 B 站的时间范围，B 站不接受时改为 0、只靠本地过滤
        for (int page = 1; page <= MAX_SEARCH_PAGES; page++) {
            // 前 2 页照常搜；之后只在有老视频被筛掉、又没凑够时才多翻
            if (page > 2 && stale.isEmpty()) break;
            boolean foundVideos = false;
            for (String keyword : keywords) {
                List<Video> found;
                try {
                    found = videos.searchAndSave(keyword, page, apiAfter);
                } catch (BilibiliApiException e) {
                    if (apiAfter == 0 || e.code() == 412) throw e;
                    apiAfter = 0;
                    warnings.add("B 站没有接受时间筛选，已改为本地按发布时间过滤。");
                    found = videos.searchAndSave(keyword, page, 0);
                }
                foundVideos |= !found.isEmpty();
                for (Video video : found) {
                    if (tooOld(video, publishedAfter)) {
                        stale.add(video.getBvid());
                        continue;
                    }
                    result.putIfAbsent(video.getBvid(), video);
                    if (!prioritizeReviews && result.size() == VIDEO_LIMIT) break;
                }
            }
            if (!foundVideos || result.size() >= VIDEO_LIMIT) break;
        }
        if (!stale.isEmpty()) warnings.add("B 站返回了 " + stale.size() + " 个超出时间范围的视频，已跳过。");
        var candidates = result.values().stream();
        if (prioritizeReviews) {
            candidates = candidates.sorted(Comparator.comparing(video ->
                    !ReportSummary.isRelatedReview(video.getTitle(), plan.topic(), plan.requiredContext())));
        }
        return candidates.limit(VIDEO_LIMIT).toList();
    }

    // 没有发布时间的不算过期，避免误删
    static boolean tooOld(Video video, long publishedAfter) {
        Long pubdate = video.getPubdate();
        return publishedAfter > 0 && pubdate != null && pubdate > 0 && pubdate < publishedAfter;
    }

    private Card analyze(long task, String question, List<Passage> passages, List<Comment> comments, AnalysisPlan plan) {
        boolean fromComments = passages.getFirst().fromComment();
        // shortcut: sample up to 48 chunks per video for the AI budget; use the stored cues to expand coverage later.
        int sampleSize = Math.min(48, passages.size());
        List<Passage> selected = new ArrayList<>(sampleSize);
        for (int i = 0; i < sampleSize; i++) selected.add(passages.get(i * passages.size() / sampleSize));
        record AnalysisInput(String question, String topic, List<Passage> passages, List<String> comments,
                             List<String> comparisonTargets, List<String> requiredContext) {}
        var analysisInput = new AnalysisInput(question, plan.topic(), selected,
                fromComments ? List.of() : comments.stream().limit(20).map(c -> clipped(c.text(), 250)).toList(),
                plan.targets(), plan.requiredContext());
        String cacheVersion = fromComments ? COMMENT_CACHE_VERSION : AiGateway.VIDEO_PROMPT;
        String key = hash(cacheVersion + "|" + ai.model() + "|" + json.writeValueAsString(analysisInput));
        String payload = null;
        if (redisEnabled) {
            try {
                payload = redis.opsForValue().get("biliscout:" + key);
            } catch (RuntimeException ignored) {
                // MySQL is authoritative; a cache outage can fall back to SQL.
            }
        }
        if (payload == null) payload = store.cached(key).orElse(null);
        Card card;
        if (payload != null) {
            card = json.readValue(payload, Card.class);
        } else {
            String prompt = fromComments ? """
                    从 B 站网友评论提取与问题直接相关的试用经验或分歧。passages 的每一项是一条评论。
                    title 是这些评论所属视频的标题。引用必须使用评论的 id。
                    返回 notes 数组，最多 4 条。每条用 text 归纳具体反馈，用 ids 引用对应评论。
                    忽略玩笑、跑题和纯提问。只归纳评论表达的观点，不判断视频是否为广告，不把评论当成事实。
                    避免用「普遍」或「大多数」概括少数评论。不足以回答时返回空 notes。
                    """ : """
                    判定视频是否明确含广告。只有可在字幕逐字找到的赞助披露、佣金链接或广告交易证据才可排除。
                    JSON 结构为 {"ad":false,"reason":"","evidenceId":"","quote":"","notes":[{"text":"与问题相关的短摘要","ids":["段落ID"]}]}。
                    ad=true 时提供 evidenceId、字幕中的原文短语 quote 和简明 reason。
                    非广告视频提取最多 4 条观点，必须有字幕引用；评论仅是线索，不能作为字幕证据。
                    无关或证据不足时 notes 返回空数组。
                    """;
            String comparisonScope = plan.targets().isEmpty() ? "" : """
                    只保留 comparisonTargets 指定型号的证据。原文必须提及完整型号，不得把标准版、Pro、Max 或 Ultra 混用。
                    """;
            String recommendationScope = plan.recommendations() ? """
                    用户要选购产品。notes 返回空数组，把实际使用反馈统一输出到 products。
                    产品和反馈必须与 question 中的全部选购条件有关。指定设备或系统时，只提取在该设备或系统上试用的反馈。
                    型号未写明时（例如「我在 Mac Studio 上用海备思，目前没有掉盘」），也要保留品牌及使用反馈在 products 里，product 填空字符串 ""。原文明确指向当前评测里的款式时，可读取标题了解设备背景。
                    反馈 quote 应说明试用结果、优缺点或适用条件。求链接、询问能否装游戏、纯提问、只有「可以」的回复、通用知识及单纯提到型号不算反馈。
                    没有符合条件的型号或品牌反馈时 products 返回空数组。
                    """ : "";
            Object modelInput = fromComments
                    ? new CommentInput(question, plan.topic(), selected.getFirst().title(),
                            selected.stream().map(p -> new CommentEvidence(p.id(), p.text())).toList(),
                            plan.targets(), plan.requiredContext())
                    : analysisInput;
            var answer = ai.askWithModel(task, fromComments ? "comment_analysis" : "video_analysis", prompt + comparisonScope + """
                    先按 question 和 topic 逐条核对来源，返回 relevantIds（notes 或 products 要引用的相关来源 ID）。
                    每个来源的正文都要能回答该主题下的具体问题。标题可用来理解正文中的指代，价格或用途相近不算相关。
                    如果没有符合主题的内容，relevantIds、notes 和 products 都返回空数组。
                    在同一个 JSON 对象中增加 "products":[{"brand":"品牌","product":"产品名或型号","ids":["来源ID"],
                    "feedback":[{"id":"来源ID","stance":"positive","quote":"原文短句"}]}]，最多 6 项。
                    只提取与问题相关且明确出现在同一来源原文中的品牌和产品。保留原文拼写，可以是只提到品牌或只提到产品，未知字段填空字符串。
                    不把材质或通用品类当品牌或具体产品，不猜型号。没有明确提及就返回空数组。
                    每项保留最多 4 条与选购相关的实际使用反馈，优点用 positive，缺点用 negative。quote 必须逐字摘自 id 对应的来源。
                    只列明确针对该款产品的体验，不能把品牌其他型号的体验归给它。购买意向、宣传语和单纯提及都不计为反馈，缺失时返回空 feedback。
                    """ + recommendationScope, modelInput);
            var output = answer.content();
            if (!output.path("notes").isArray() || (!fromComments && !output.path("ad").isBoolean())) {
                throw new IllegalStateException("视频判定响应不完整");
            }
            var allowed = new LinkedHashMap<String, Passage>();
            selected.forEach(p -> allowed.put(p.id(), p));
            String evidence = output.path("evidenceId").asString();
            String quote = output.path("quote").asString().strip();
            String reason = clipped(output.path("reason").asString().strip(), 200);
            boolean ad = !fromComments && output.path("ad").asBoolean() && !reason.isBlank() && quote.length() >= 4
                    && allowed.containsKey(evidence) && allowed.get(evidence).text().contains(quote)
                    && matchesTopic(allowed.get(evidence), plan.topic());
            JsonNode relevantIds = output.path("relevantIds");
            var relevant = new LinkedHashMap<String, Passage>();
            if (relevantIds.isArray()) {
                for (JsonNode id : relevantIds) {
                    Passage passage = allowed.get(id.asString());
                    if (passage != null && matchesTopic(passage, plan.topic())) relevant.put(passage.id(), passage);
                }
            } else if (!ad && (!output.path("notes").isEmpty() || !output.path("products").isEmpty())) {
                throw new IllegalStateException("视频分析缺少相关来源");
            }
            List<Note> notes = ad || plan.recommendations() ? List.of()
                    : parseNotes(output.path("notes"), allowed.keySet(), 4).stream()
                    .filter(note -> relevant.keySet().containsAll(note.ids())).toList();
            List<ProductEvidence> products = ad ? List.of() : parseProducts(output.path("products"), relevant);
            if (plan.recommendations()) {
                List<ProductEvidence> verified = recommendationEvidence(products, relevant, plan);
                notes = recommendationNotes(products, verified, relevant, plan);
                products = verified;
            }
            card = new Card(ad, ad ? reason : "", ad ? evidence : "", notes, products);
            if (!ai.model().equals(answer.model())) return card;
            payload = json.writeValueAsString(card);
            store.cache(key, payload);
        }
        if (redisEnabled) {
            try {
                redis.opsForValue().set("biliscout:" + key, payload, Duration.ofHours(24));
            } catch (RuntimeException ignored) {
                // The analysis is already stored in MySQL.
            }
        }
        return card;
    }

    private static boolean matchesTopic(Passage passage, String topic) {
        return topic.isEmpty() || ReportSummary.includesTopic(passage.title(), topic)
                || ReportSummary.includesTopic(passage.text(), topic);
    }

    static List<Note> parseNotes(JsonNode rows, Set<String> allowed, int limit) {
        List<Note> result = new ArrayList<>();
        for (JsonNode row : rows) {
            parseNote(row, allowed).ifPresent(result::add);
            if (result.size() == limit) break;
        }
        return result;
    }

    static Optional<Note> parseNote(JsonNode row, Set<String> allowed) {
        String text = clipped(row.path("text").asString().strip(), 600);
        Set<String> ids = new LinkedHashSet<>();
        for (JsonNode id : row.path("ids")) {
            if (allowed.contains(id.asString())) ids.add(id.asString());
            if (ids.size() == 5) break;
        }
        if (text.isBlank() || text.equals("有网友提到的具体反馈") || ids.isEmpty()) return Optional.empty();
        String category = row.path("category").asString();
        if (!List.of("观点", "产品", "分歧").contains(category)) category = null;
        return Optional.of(new Note(text, List.copyOf(ids), category));
    }

    static Claim claim(Note note, Map<String, Passage> passages, boolean demo) {
        return new Claim(note.text(), note.ids().stream().map(id -> passages.get(id).source(demo)).toList(),
                note.category());
    }

    private static List<ProductEvidence> parseProducts(JsonNode rows, Map<String, Passage> passages) {
        var result = new ArrayList<ProductEvidence>();
        for (JsonNode row : rows) {
            String brand = row.path("brand").asString("").strip();
            String product = row.path("product").asString("").strip();
            if ((brand.isBlank() && product.isBlank()) || brand.length() > 80 || product.length() > 80) continue;

            var ids = new LinkedHashSet<String>();
            for (JsonNode id : row.path("ids")) {
                Passage passage = passages.get(id.asString());
                if (passage == null) continue;
                boolean hasBrand = brand.isEmpty() || ReportSummary.includesTopic(passage.text(), brand);
                boolean hasProduct = product.isEmpty() || ReportSummary.includesTopic(passage.text(), product);
                if (hasBrand && hasProduct) {
                    ids.add(passage.id());
                    if (ids.size() == 3) break;
                }
            }
            if (!ids.isEmpty()) {
                var feedback = new ArrayList<FeedbackEvidence>();
                for (JsonNode item : row.path("feedback")) {
                    String id = item.path("id").asString("");
                    String stance = item.path("stance").asString("");
                    String quote = item.path("quote").asString("").strip();
                    if (ids.contains(id) && List.of("positive", "negative").contains(stance)
                            && quote.length() >= 4 && quote.length() <= 120
                            && (passages.get(id).text().contains(quote)
                                || ReportSummary.containsNormalized(passages.get(id).text(), quote))) {
                        feedback.add(new FeedbackEvidence(id, stance.equals("positive"), quote));
                        if (feedback.size() == 4) break;
                    }
                }
                result.add(new ProductEvidence(brand, product, List.copyOf(ids), feedback));
            }
            if (result.size() == 6) break;
        }
        return result;
    }

    private static List<ProductEvidence> recommendationEvidence(List<ProductEvidence> products,
                                                                Map<String, Passage> passages, AnalysisPlan plan) {
        var result = new ArrayList<ProductEvidence>();
        for (ProductEvidence product : products) {
            if (product.product().isBlank() || ReportSummary.sameProduct("", product.product(), plan.topic())) continue;
            List<FeedbackEvidence> feedback = product.feedback().stream().filter(item -> {
                Passage source = passages.get(item.id());
                return ReportSummary.reportsExperience(source.text(), item.quote())
                        && !ReportSummary.conflictsWithContext(source.text(), plan.requiredContext())
                        && plan.requiredContext().stream().allMatch(term -> ReportSummary.includesTopic(source.text(), term));
            }).toList();
            if (!feedback.isEmpty()) {
                List<String> ids = feedback.stream().map(FeedbackEvidence::id).distinct().toList();
                result.add(new ProductEvidence(product.brand(), product.product(), ids, feedback));
            }
        }
        return result;
    }

    private static List<Note> recommendationNotes(List<ProductEvidence> products, List<ProductEvidence> verified,
                                                  Map<String, Passage> passages, AnalysisPlan plan) {
        Set<FeedbackEvidence> verifiedFeedback = new HashSet<>();
        verified.forEach(product -> verifiedFeedback.addAll(product.feedback()));
        var result = new ArrayList<Note>();
        for (ProductEvidence product : products) {
            boolean hasModel = !product.product().isBlank() && !ReportSummary.sameProduct("", product.product(), plan.topic());
            String name = hasModel ? product.product() : product.brand();
            if (name.isBlank()) continue;
            for (FeedbackEvidence item : product.feedback()) {
                if (verifiedFeedback.contains(item)) continue;
                Passage source = passages.get(item.id());
                if (!ReportSummary.reportsExperience(source.text(), item.quote())) continue;
                if (ReportSummary.conflictsWithContext(source.text(), plan.requiredContext())) continue;
                boolean confirmedContext = plan.requiredContext().stream()
                        .allMatch(term -> ReportSummary.includesTopic(source.text(), term));
                boolean reviewContext = ReportSummary.isRelatedReview(source.title(), plan.topic(), plan.requiredContext());
                if (!confirmedContext && !reviewContext) continue;
                String limitation = hasModel ? "（使用环境参照视频标题）" : "（具体型号待确认）";
                result.add(new Note(name + "的使用反馈「" + item.quote() + "」" + limitation,
                        List.of(item.id()), "选购线索"));
                if (result.size() == 6) return result;
            }
        }
        return result;
    }

    // 有反馈的独立来源少于这个数，不参与排名
    static final int MIN_RANKED_SOURCES = 2;

    static List<ProductMention> productMentions(List<ProductEvidence> products, Map<String, Passage> passages,
                                                boolean demo) {
        record Name(String brand, String product) {}
        var byName = new LinkedHashMap<Name, List<ProductEvidence>>();
        for (ProductEvidence product : products) {
            String brand = nameKey(product.brand());
            String model = nameKey(product.product());
            // AI 常把品牌写进型号（「亚朵二代低枕」），比较前去掉
            if (!brand.isEmpty() && model.startsWith(brand) && model.length() > brand.length()) {
                model = model.substring(brand.length());
            }
            var key = new Name(brand, model);
            byName.computeIfAbsent(key, ignored -> new ArrayList<>()).add(product);
        }
        // 原文只说型号、没说品牌的，型号只对得上唯一一个带品牌的组时并过去，避免同款拆成两组
        for (var name : List.copyOf(byName.keySet())) {
            if (!name.brand().isEmpty() || name.product().isEmpty()) continue;
            var owners = byName.keySet().stream()
                    .filter(other -> !other.brand().isEmpty() && other.product().equals(name.product())).toList();
            if (owners.size() == 1) byName.get(owners.getFirst()).addAll(byName.remove(name));
        }
        // 先按分数，同分时来源多的在前；证据不足的排最后
        var ranked = byName.values().stream().map(group -> scoreProduct(group, passages, demo))
                .sorted(Comparator.comparing(ProductMention::score, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(ProductMention::voices, Comparator.reverseOrder()))
                .toList();
        var result = new ArrayList<ProductMention>(ranked.size());
        Integer previousScore = null;
        int rank = 0;
        for (ProductMention product : ranked) {
            if (product.score() != null) {
                if (!product.score().equals(previousScore)) rank = result.size() + 1;
                previousScore = product.score();
                result.add(product.withRank(rank));
            } else {
                result.add(product);
            }
        }
        return result;
    }

    private static ProductMention scoreProduct(List<ProductEvidence> group, Map<String, Passage> passages, boolean demo) {
        record FeedbackKey(String id, boolean positive) {}
        var unique = new LinkedHashMap<FeedbackKey, FeedbackEvidence>();
        var quotes = new HashSet<String>();
        for (ProductEvidence product : group) {
            for (FeedbackEvidence item : product.feedback()) {
                var key = new FeedbackKey(item.id(), item.positive());
                if (!unique.containsKey(key) && quotes.add(item.quote())) unique.put(key, item);
            }
        }
        // 一个视频算一个来源，一条评论算一个来源；同一来源有好有坏就各记一票
        var positiveVoices = new LinkedHashMap<String, FeedbackEvidence>();
        var negativeVoices = new LinkedHashMap<String, FeedbackEvidence>();
        for (FeedbackEvidence item : unique.values()) {
            (item.positive() ? positiveVoices : negativeVoices).putIfAbsent(voice(passages.get(item.id())), item);
        }
        var voices = new HashSet<String>(positiveVoices.keySet());
        voices.addAll(negativeVoices.keySet());
        int commentSources = (int) voices.stream().filter(v -> v.startsWith("c:")).count();
        int videoSources = voices.size() - commentSources;
        int votes = positiveVoices.size() + negativeVoices.size();
        // 好坏各先垫一票，样本少时分数靠近 50
        Integer score = voices.size() < MIN_RANKED_SOURCES ? null
                : (int) Math.round((positiveVoices.size() + 1) * 100.0 / (votes + 2));
        // 理由优先取不同来源
        var reasons = java.util.stream.Stream.concat(positiveVoices.values().stream().limit(2),
                        negativeVoices.values().stream().limit(2))
                .map(item -> new ProductReason(item.positive(), item.quote(), passages.get(item.id()).source(demo))).toList();
        var sources = group.stream().flatMap(product -> product.ids().stream()).distinct().limit(3)
                .map(id -> passages.get(id).source(demo)).toList();
        var first = group.getFirst();
        return new ProductMention(first.brand(), first.product(), sources, score, null, unique.size(), reasons,
                videoSources, commentSources);
    }

    // 分组用：忽略大小写和空白
    private static String nameKey(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static String voice(Passage passage) {
        return passage.fromComment() ? "c:" + passage.id() : "v:" + passage.bvid();
    }

    private static List<Passage> commentPassages(Video video, List<Comment> comments) {
        return comments.stream().sorted(Comparator.comparingLong(Comment::likes).reversed())
                .limit(COMMENT_ANALYSIS_LIMIT)
                .map(comment -> new Passage(video.getBvid() + "-c-" + comment.id(), video.getBvid(),
                        video.getTitle(), 0, 0, clipped(comment.text(), 250)))
                .toList();
    }

    static List<Passage> chunk(Video video, List<Cue> cues) {
        List<Passage> passages = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        int page = 0;
        int seconds = 0;
        for (Cue cue : cues.stream().sorted(Comparator.comparingInt(Cue::page).thenComparingDouble(Cue::from)).toList()) {
            if (!buffer.isEmpty() && (page != cue.page() || cue.from() - seconds >= 25
                    || buffer.length() + cue.text().length() > 450)) {
                addPassage(video, passages, buffer, page, seconds);
                buffer.setLength(0);
            }
            if (buffer.isEmpty()) {
                page = cue.page();
                seconds = (int) cue.from();
            } else {
                buffer.append(' ');
            }
            buffer.append(clipped(cue.text(), 450));
        }
        if (!buffer.isEmpty()) addPassage(video, passages, buffer, page, seconds);
        return passages;
    }

    private static void addPassage(Video video, List<Passage> result, StringBuilder text, int page, int seconds) {
        result.add(new Passage(video.getBvid() + "-" + (result.size() + 1), video.getBvid(),
                video.getTitle(), page, seconds, text.toString()));
    }

    private Card demoCard(List<Passage> passages, boolean ad) {
        return new Card(ad, ad ? "示例字幕披露品牌赞助和专属返佣链接。" : "", passages.getFirst().id(),
                ad ? List.of() : passages.stream().map(p -> new Note(p.text(), List.of(p.id()))).toList());
    }

    static String clipped(String text, int max) {
        if (text.length() <= max) return text;
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end);
    }

    static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @PreDestroy
    void shutdown() {
        analysts.shutdownNow();
    }
}
