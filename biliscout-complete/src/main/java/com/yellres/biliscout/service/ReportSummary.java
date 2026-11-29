package com.yellres.biliscout.service;

import com.yellres.biliscout.service.ResearchData.Claim;
import com.yellres.biliscout.service.ResearchData.Comparison;
import com.yellres.biliscout.service.ResearchData.Note;
import com.yellres.biliscout.service.ResearchData.Passage;
import com.yellres.biliscout.service.ResearchData.ProductEvidence;
import tools.jackson.databind.JsonNode;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class ReportSummary {
    private static final Pattern PRICE_ONLY = Pattern.compile(
            "(?:预算|价格|价位|人民币|元|块钱?|以内|以下|以上|左右|上下|不超过|[\\d¥.,+~一二三四五六七八九十百千万内的档-])+");
    private static final Pattern BUDGET_PHRASE = Pattern.compile(
            "(?:\\d+(?:\\.\\d+)?|[一二两三四五六七八九十百千万]+)\\s*(?:元|块)(?:以内|以下|左右|上下)?");
    private static final Pattern RECOMMENDATION_REQUEST = Pattern.compile("好用的|哪(?:几)?款|值得买|推荐[。？?！!]*$");
    private static final Pattern QUESTION_END = Pattern.compile("[吗么嘛？?][\\s。，！!？?]*$");
    private static final Pattern NON_EXPERIENCE = Pattern.compile(
            "求链接|找(?:一下)?链接|发(?:个|一下)?链接|链接在哪|哪里买|在哪买|^(?:据说|听说|请问|有没有人|有人试过|能不能|能否|可不可以)|装游戏");
    private static final Pattern REVIEW_TITLE = Pattern.compile("评测|测评|实测|横评|亲测|对比|体验");
    private static final Pattern REFERS_TO_REVIEW = Pattern.compile("同款|视频(?:里|中|的)|其中.{0,30}(?:款|型号)");
    private static final Pattern COMPARISON_REQUEST = Pattern.compile("还是|对比|比较|相比|区别|(?i)\\bvs\\b");

    private ReportSummary() {}

    static boolean validTopic(String topic, String question) {
        String key = normalized(topic);
        return topic.length() <= 60 && key.codePoints().anyMatch(Character::isLetter) && !PRICE_ONLY.matcher(key).matches()
                && includesTopic(question, topic);
    }

    static boolean validSearchKeyword(String keyword, String topic, List<String> context) {
        String key = normalized(keyword);
        if (keyword == null || keyword.isBlank() || keyword.length() > 80 || topic.isBlank()) return false;
        if (PRICE_ONLY.matcher(key).matches()) return false;
        return includesTopic(keyword, topic) && context.stream().allMatch(term -> includesTopic(keyword, term));
    }

    static String extractBudget(String question) {
        var matcher = BUDGET_PHRASE.matcher(question);
        return matcher.find() ? matcher.group().replaceAll("\\s+", "") : "";
    }

    static boolean includesTopic(String text, String topic) {
        return normalized(text).replace("拓展坞", "扩展坞")
                .contains(normalized(topic).replace("拓展坞", "扩展坞"));
    }

    static boolean containsNormalized(String text, String part) {
        String target = normalized(part);
        return !target.isEmpty() && normalized(text).contains(target);
    }

    static boolean wantsRecommendations(String question, String intent) {
        return "recommendation".equals(intent) || RECOMMENDATION_REQUEST.matcher(question).find();
    }

    static boolean reportsExperience(String text, String quote) {
        return Stream.of(text.split("(?<=[。！？!?\\n])"))
                .anyMatch(sentence -> containsNormalized(sentence, quote)
                        && !QUESTION_END.matcher(sentence.strip()).find()
                        && !NON_EXPERIENCE.matcher(sentence.strip()).find());
    }

    static boolean conflictsWithContext(String text, List<String> context) {
        boolean requiresApple = context.stream().anyMatch(term -> {
            String key = normalized(term);
            return key.contains("mac") || key.contains("苹果") || key.contains("ios");
        });
        if (!requiresApple) return false;
        String lower = normalized(text);
        return lower.contains("windows") && !lower.contains("mac");
    }

    static boolean isRelatedReview(String title, String topic, List<String> context) {
        return !topic.isBlank() && !context.isEmpty() && includesTopic(title, topic)
                && context.stream().allMatch(term -> includesTopic(title, term)) && REVIEW_TITLE.matcher(title).find();
    }

    static boolean refersToReview(String text) {
        return REFERS_TO_REVIEW.matcher(text).find();
    }

    static List<String> targets(JsonNode rows, JsonNode modelMentions, String question) {
        if (!COMPARISON_REQUEST.matcher(question).find()) return List.of();
        String[] options = question.split("(?i)还是|\\s+vs\\.?\\s+");
        if (options.length >= 2 && options.length <= 3) {
            var candidates = new ArrayList<String>();
            modelMentions.forEach(row -> candidates.add(row.asString("").strip()));
            rows.forEach(row -> candidates.add(row.asString("").strip()));
            var exact = new ArrayList<String>();
            for (String option : options) {
                candidates.stream().filter(name -> validTarget(name, option))
                        .max(Comparator.comparingInt(name -> normalized(name).length())).ifPresent(exact::add);
            }
            if (exact.size() == options.length
                    && exact.stream().map(ReportSummary::normalized).distinct().count() == options.length) {
                return List.copyOf(exact);
            }
            return List.of();
        }
        Map<String, String> targets = new LinkedHashMap<>();
        for (JsonNode row : rows) {
            String name = row.asString("").strip();
            if (!validTarget(name, question)) continue;
            targets.putIfAbsent(normalized(name), name);
            if (targets.size() == 3) break;
        }
        if (targets.size() < 2) return List.of();
        return List.copyOf(targets.values());
    }

    private static boolean validTarget(String name, String text) {
        return normalized(name).length() >= 2 && name.length() <= 60 && mentions(text, name);
    }

    static Map<String, List<String>> sourcesByTarget(List<String> targets, List<Note> notes,
                                                    Map<String, Passage> passages) {
        var evidence = new LinkedHashMap<String, List<String>>();
        List<String> ids = notes.stream().flatMap(note -> note.ids().stream()).distinct().toList();
        for (String target : targets) {
            evidence.put(target, ids.stream().filter(id -> mentions(passages.get(id).text(), target)).toList());
        }
        return evidence;
    }

    static List<Comparison> comparisons(Map<String, List<String>> sourcesByTarget, JsonNode rows,
                                        List<Note> notes, Map<String, Passage> passages) {
        var result = new LinkedHashMap<String, Claim>();
        for (JsonNode row : rows) {
            String returnedName = normalized(row.path("name").asString(""));
            String name = sourcesByTarget.keySet().stream().filter(key -> normalized(key).equals(returnedName))
                    .findFirst().orElse(null);
            if (name == null || result.containsKey(name)) continue;
            ResearchPipeline.parseNote(row, Set.copyOf(sourcesByTarget.get(name)))
                    .map(note -> ResearchPipeline.claim(note, passages, false))
                    .ifPresent(claim -> result.put(name, claim));
        }
        return sourcesByTarget.entrySet().stream().map(entry -> {
            Claim assessment = result.get(entry.getKey());
            if (assessment == null) {
                assessment = notes.stream().filter(note -> entry.getValue().containsAll(note.ids())).findFirst()
                        .map(note -> ResearchPipeline.claim(note, passages, false)).orElse(null);
            }
            return new Comparison(entry.getKey(), assessment);
        }).toList();
    }

    static List<Note> relevantNotes(List<Note> notes, Map<String, List<String>> sourcesByTarget) {
        Set<String> targetIds = sourcesByTarget.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        Map<String, Note> unique = new LinkedHashMap<>();
        for (Note note : notes) {
            if (!sourcesByTarget.isEmpty() && !targetIds.containsAll(note.ids())) continue;
            unique.merge(normalized(note.text()), note, (first, duplicate) -> new Note(first.text(),
                    Stream.concat(first.ids().stream(), duplicate.ids().stream()).distinct().limit(5).toList(),
                    first.category()));
        }
        return List.copyOf(unique.values());
    }

    static boolean requestedProduct(ProductEvidence item, List<String> targets) {
        return targets.stream().anyMatch(target -> sameProduct(item.brand(), item.product(), target));
    }

    static boolean sameProduct(String brand, String product, String name) {
        String brandKey = normalized(brand);
        String productKey = normalized(product);
        return (productKey.startsWith(brandKey) ? productKey : brandKey + productKey).equals(normalized(name));
    }

    static boolean mentions(String text, String name) {
        String content = normalized(text);
        String target = normalized(name);
        if (target.isEmpty()) return false;
        int endOfMatch = 0;
        while (true) {
            int start = content.indexOf(target, endOfMatch);
            if (start < 0) return false;
            endOfMatch = start + target.length();
            // 荣耀 300 Ultra、小米 18 Pro Max 和类似后缀属于不同型号。
            if (endOfMatch == content.length()) return true;
            char next = content.charAt(endOfMatch);
            boolean asciiSuffix = (next >= 'a' && next <= 'z') || (next >= '0' && next <= '9') || next == '+';
            if (!asciiSuffix && !content.startsWith("至尊版", endOfMatch)
                    && !content.startsWith("青春版", endOfMatch) && !content.startsWith("增强版", endOfMatch)) return true;
        }
    }

    private static String normalized(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("(?U)\\s+", "");
    }
}
