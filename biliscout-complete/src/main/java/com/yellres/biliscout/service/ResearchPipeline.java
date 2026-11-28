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
    private static final int COMMENT_ANALYSIS_LIMIT = 40;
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
    private final int recentDays;
    private final ExecutorService analysts = Executors.newFixedThreadPool(3);

    public ResearchPipeline(ResearchStore store, VideoService videos, VideoCollector collector, AiGateway ai,
                            VectorIndex vectors, ObjectMapper json, StringRedisTemplate redis,
                            @Value("${scout.redis}") boolean redisEnabled, @Value("${scout.demo}") boolean demo,
                            @Value("${scout.recent-days:180}") int recentDays) {
        this.store = store;
        this.videos = videos;
        this.collector = collector;
        this.ai = ai;
        this.vectors = vectors;
        this.json = json;
        this.redis = redis;
        this.redisEnabled = redisEnabled;
        this.demo = demo;
        this.recentDays = recentDays;
    }

    public boolean demo() { return demo; }
    public boolean ready() { return demo || ai.configured(); }

    private record Work(Video video, List<Passage> passages, CompletableFuture<Optional<Card>> card) {}

    public void run(long task, String question) {
        try {
            produceReport(task, question);
        } catch (BilibiliApiException e) {
            store.fail(task, e.getMessage());
        } catch (AiGateway.ConfigurationException e) {
            store.fail(task, "DeepSeek 拒绝了凭据，请检查 DEEPSEEK_API_KEY");
        } catch (RuntimeException e) {
            log.error("Research task {} failed ({})", task, e.getClass().getSimpleName());
            store.fail(task, "无法生成报告，请检查服务配置后重新提交");
        }
    }

    private void produceReport(long task, String question) {
        var warnings = new ArrayList<String>();
        store.stage(task, TaskStatus.REWRITING_QUERY, "整理搜索关键词");
        List<String> keywords = keywords(task, question, warnings);
        store.stage(task, TaskStatus.SEARCHING, demo ? "加载离线演示材料" : "搜索 B 站视频");
        var examples = demo ? DemoMaterial.forQuestion(question) : List.<DemoMaterial.Example>of();
        // 只看最近 recentDays 天发布的视频，0 表示不限
        long publishedAfter = demo || recentDays <= 0 ? 0
                : System.currentTimeMillis() / 1000 - recentDays * 86_400L;
        List<Video> candidates = demo ? examples.stream().map(DemoMaterial.Example::video).toList()
                : search(keywords, publishedAfter, warnings);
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
                            : analyze(task, question, evidence, material.comments()));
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
        int used = 0;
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
                used++;
                item.passages().forEach(p -> eligible.put(p.id(), p));
                notes.addAll(card.notes());
                products.addAll(card.products());
            }
        }
        if (unreviewed > 0) warnings.add("部分视频的 AI 分析失败，已从报告和追问材料中排除。");

        store.stage(task, TaskStatus.SUMMARIZING, "生成附有来源的报告");
        List<Note> findings = notes;
        boolean hasComments = eligible.values().stream().anyMatch(Passage::fromComment);
        String overview = notes.isEmpty() && products.isEmpty() ? "本次没有取得足以形成结论的字幕或评论。"
                : "根据纳入的视频整理出以下观察。";
        if (hasComments) warnings.add("标记为评论的来源是网友反馈。视频广告判定使用字幕证据。");
        if (!demo && !notes.isEmpty()) {
            try {
                JsonNode summary = ai.ask(task, "summary", """
                        合并相近观点，保留分歧和条件。返回 {"findings":[{"text":"摘要","ids":["原观点引用ID"],"category":"观点"}]}。
                        category 只能为 观点、产品、分歧。产品只列材料明确提及的名称，不推断产品。每条结论必须有 ids，最多 10 条。
                        ID 中包含 -c- 的材料来自网友评论。用「有评论提到」归属相关经验，保留分歧，不将评论当成视频陈述或已验证事实。
                        """, Map.of("question", question, "notes", notes));
                var allowed = new HashSet<String>();
                notes.forEach(n -> allowed.addAll(n.ids()));
                var merged = parseNotes(summary.path("findings"), allowed, 10);
                if (merged.isEmpty()) throw new IllegalStateException("汇总没有可核验的引用");
                findings = merged;
            } catch (RuntimeException e) {
                warnings.add("AI 汇总失败，报告保留逐视频观点及其出处。");
            }
        }
        List<Claim> claims = findings.stream().limit(30).map(note -> claim(note, eligible, demo)).toList();
        var passagesForFollowup = List.copyOf(eligible.values());
        if (!demo && !eligible.isEmpty() && !ai.embeddingsConfigured()) {
            warnings.add("未配置向量服务，追问将使用关键词检索。");
        }
        store.complete(task, new Report(demo, overview, claims, excluded, candidates.size(), collected, noSubtitles,
                unavailable, unreviewed, used, keywords, warnings, productMentions(products, eligible, demo),
                collectedComments, publishedAfter > 0 ? publishedAfter : null),
                passagesForFollowup);
        if (!demo && ai.embeddingsConfigured() && !passagesForFollowup.isEmpty()) vectors.enqueue(task, passagesForFollowup);
    }

    private List<String> keywords(long task, String question, List<String> warnings) {
        if (!demo) {
            try {
                var answer = ai.ask(task, "rewrite", """
                        为 B 站视频搜索生成 1 至 3 组中文短关键词，保留原问题的主题和关键条件。
                        JSON 结构为 {"keywords":["关键词"]}。
                        """, Map.of("question", question));
                var result = new LinkedHashSet<String>();
                for (JsonNode value : answer.path("keywords")) {
                    String word = clipped(value.asString().strip(), 60);
                    if (!word.isBlank()) result.add(word);
                    if (result.size() == 3) break;
                }
                if (!result.isEmpty()) return List.copyOf(result);
            } catch (AiGateway.ConfigurationException e) {
                throw e;
            } catch (RuntimeException e) {
                log.warn("Rewrite unavailable for task {}", task);
            }
            warnings.add("关键词改写失败，已使用原问题搜索。");
        }
        return List.of(clipped(question, 60));
    }

    private List<Video> search(List<String> keywords, long publishedAfter, List<String> warnings) {
        var result = new LinkedHashMap<String, Video>();
        var stale = new HashSet<String>();
        long apiAfter = publishedAfter; // 传给 B 站的时间范围，B 站不接受时改为 0、只靠本地过滤
        for (int page = 1; page <= MAX_SEARCH_PAGES; page++) {
            // 前 2 页照常搜；之后只在有老视频被筛掉、又没凑够时才多翻
            if (page > 2 && stale.isEmpty()) break;
            boolean anyResult = false;
            for (String keyword : keywords) {
                List<Video> found;
                try {
                    found = videos.searchAndSave(keyword, page, apiAfter);
                } catch (BilibiliApiException e) {
                    // 412 是被限流，按原来的暂停处理；其它错误多半是不认时间参数，去掉参数重搜一次
                    if (apiAfter == 0 || e.code() == 412) throw e;
                    apiAfter = 0;
                    warnings.add("B 站没有接受时间筛选，已改为本地按发布时间过滤。");
                    found = videos.searchAndSave(keyword, page, 0);
                }
                anyResult |= !found.isEmpty();
                for (Video video : found) {
                    // B 站不认时间参数时的兜底：本地再按发布时间筛一遍
                    if (tooOld(video, publishedAfter)) {
                        stale.add(video.getBvid());
                        continue;
                    }
                    result.putIfAbsent(video.getBvid(), video);
                    if (result.size() == VIDEO_LIMIT) return withStaleWarning(result, stale, warnings);
                }
            }
            if (!anyResult) break;
        }
        return withStaleWarning(result, stale, warnings);
    }

    private static List<Video> withStaleWarning(Map<String, Video> result, Set<String> stale, List<String> warnings) {
        if (!stale.isEmpty()) warnings.add("B 站返回了 " + stale.size() + " 个超出时间范围的视频，已跳过。");
        return List.copyOf(result.values());
    }

    // 没有发布时间的不算过期，避免误删
    static boolean tooOld(Video video, long publishedAfter) {
        Long pubdate = video.getPubdate();
        return publishedAfter > 0 && pubdate != null && pubdate > 0 && pubdate < publishedAfter;
    }

    private Card analyze(long task, String question, List<Passage> passages, List<Comment> comments) {
        boolean fromComments = passages.getFirst().fromComment();
        // shortcut: sample up to 48 chunks per video for the AI budget; use the stored cues to expand coverage later.
        int sampleSize = Math.min(48, passages.size());
        List<Passage> selected = new ArrayList<>(sampleSize);
        for (int i = 0; i < sampleSize; i++) selected.add(passages.get(i * passages.size() / sampleSize));
        record AnalysisInput(String question, List<Passage> passages, List<String> comments) {}
        var input = new AnalysisInput(question, selected,
                fromComments ? List.of() : comments.stream().limit(20).map(c -> clipped(c.text(), 250)).toList());
        String promptVersion = fromComments ? AiGateway.COMMENT_PROMPT : AiGateway.VIDEO_PROMPT;
        String key = hash(promptVersion + "|" + ai.model() + "|" + json.writeValueAsString(input));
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
                    返回 {"notes":[{"text":"有网友提到的具体反馈","ids":["评论ID"]}]}，最多 4 条。
                    忽略玩笑、跑题和纯提问。只归纳评论表达的观点，不判断视频是否为广告，不把评论当成事实。
                    避免用「普遍」或「大多数」概括少数评论。不足以回答时返回空 notes。
                    """ : """
                    判定视频是否明确含广告。只有可在字幕逐字找到的赞助披露、佣金链接或广告交易证据才可排除。
                    JSON 结构为 {"ad":false,"reason":"","evidenceId":"","quote":"","notes":[{"text":"与问题相关的短摘要","ids":["段落ID"]}]}。
                    ad=true 时提供 evidenceId、字幕中的原文短语 quote 和简明 reason。
                    非广告视频提取最多 4 条观点，必须有字幕引用；评论仅是线索，不能作为字幕证据。
                    无关或证据不足时 notes 返回空数组。
                    """;
            var output = ai.ask(task, fromComments ? "comment_analysis" : "video_analysis", prompt + """
                    在同一个 JSON 对象中增加 "products":[{"brand":"品牌","product":"产品名或型号","ids":["来源ID"],
                    "feedback":[{"id":"来源ID","stance":"positive","quote":"原文短句"}]}]，最多 6 项。
                    只提取与问题相关且明确出现在同一来源原文中的品牌和产品。保留原文拼写，可以是只提到品牌或只提到产品，未知字段填空字符串。
                    不把材质或通用品类当品牌，不猜型号。没有明确提及就返回空数组。
                    每项保留最多 4 条与选购相关的实际使用反馈，优点用 positive，缺点用 negative。quote 必须逐字摘自 id 对应的来源。
                    只列明确针对该款产品的体验，不能把品牌其他型号的体验归给它。购买意向、宣传语和单纯提及都不计为反馈，缺失时返回空 feedback。
                    """, input);
            if (!output.path("notes").isArray() || (!fromComments && !output.path("ad").isBoolean())) {
                throw new IllegalStateException("视频判定响应不完整");
            }
            var allowed = new LinkedHashMap<String, Passage>();
            selected.forEach(p -> allowed.put(p.id(), p));
            String evidence = output.path("evidenceId").asString();
            String quote = output.path("quote").asString().strip();
            String reason = clipped(output.path("reason").asString().strip(), 200);
            boolean ad = !fromComments && output.path("ad").asBoolean() && !reason.isBlank() && quote.length() >= 4
                    && allowed.containsKey(evidence) && allowed.get(evidence).text().contains(quote);
            card = new Card(ad, ad ? reason : "", ad ? evidence : "",
                    ad ? List.of() : parseNotes(output.path("notes"), allowed.keySet(), 4),
                    ad ? List.of() : parseProducts(output.path("products"), allowed));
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
        if (text.isBlank() || ids.isEmpty()) return Optional.empty();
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

            String matchBrand = brand.toLowerCase(Locale.ROOT);
            String matchProduct = product.toLowerCase(Locale.ROOT);
            var ids = new LinkedHashSet<String>();
            for (JsonNode id : row.path("ids")) {
                Passage passage = passages.get(id.asString());
                if (passage == null) continue;
                String raw = passage.text().toLowerCase(Locale.ROOT);
                if (raw.contains(matchBrand) && raw.contains(matchProduct)) {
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
                            && quote.length() >= 4 && quote.length() <= 120 && passages.get(id).text().contains(quote)) {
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
