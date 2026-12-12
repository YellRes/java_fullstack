package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.Video;

import java.time.Instant;
import java.time.Year;
import java.time.ZoneId;
import java.util.List;
import java.util.regex.Pattern;

record LocalVenue(String location, String topic, Integer year) {
    private static final String INTERNET_CAFE = "网咖|网吧|电竞馆";
    private static final String IMAX_CINEMA = "IMAX 影院";
    private static final Pattern CAFE_TOPIC = Pattern.compile(INTERNET_CAFE);
    private static final Pattern CAFE_TITLE = Pattern.compile(INTERNET_CAFE + "|电竞[，,。！!：:、\\s]|电竞$");
    private static final Pattern IMAX = Pattern.compile("(?i)(?<![a-z])imax");
    private static final Pattern CINEMA = Pattern.compile("影院|影城|电影院|影厅|映前秀|[Ii][Mm][Aa][Xx]\\s*厅");
    private static final Pattern YEAR = Pattern.compile("(?<![0-9A-Za-z])20[0-9]{2}(?![0-9A-Za-z])");
    private static final String CITY_FOLLOWER = INTERNET_CAFE + "|IMAX|影院|影城|电影院|20[0-9]{2}";
    private static final Pattern LEADING_CITY = Pattern.compile(
            "^(?:20[0-9]{2}\\s*年?\\s*)?([\\p{IsHan}]{2,7}?)(?:市(?=\\s*(?:" + CITY_FOLLOWER + "))"
                    + "|\\s+(?:" + CITY_FOLLOWER + "))", Pattern.CASE_INSENSITIVE);
    private static final Pattern GENERIC_LOCATION = Pattern.compile(INTERNET_CAFE + "|^(?:周边|附近|本地|同城|推荐|想找|寻找)$");
    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");

    static LocalVenue from(String question, String intent, String location, String topic) {
        boolean cafe = CAFE_TOPIC.matcher(question).find() && (topic.isBlank() || CAFE_TOPIC.matcher(topic).matches());
        boolean imax = IMAX.matcher(question).find() && CINEMA.matcher(question).find();
        if (!cafe && !imax && !"local_venue".equals(intent)) return null;
        location = location.strip();
        if (!location.matches("[\\p{IsHan}]{2,12}") || !question.contains(location)) {
            var city = LEADING_CITY.matcher(question.strip());
            if ((!cafe && !imax) || !city.find()) return null;
            location = city.group(1);
        }
        location = location.replaceFirst("市$", "");
        String category = imax ? IMAX_CINEMA : cafe ? "网咖" : topic;
        if (GENERIC_LOCATION.matcher(location).find()
                || !cafe && !imax && !ReportSummary.validTopic(category, question)) return null;
        var years = YEAR.matcher(question).results().map(match -> Integer.valueOf(match.group())).distinct().toList();
        return new LocalVenue(location, category, years.size() == 1 ? years.getFirst() : null);
    }

    List<String> keywords(String question) {
        if (topic.equals("网咖")) {
            return List.of(question, location + " 网咖 探店", location + " 网吧 体验", location + " 电竞馆");
        }
        return List.of(question, location + " " + topic + " 探店", location + " " + topic + " 体验");
    }

    boolean imaxCinema() {
        return topic.equals(IMAX_CINEMA);
    }

    long publishedAfter() {
        return year == null ? 0 : Year.of(year).atDay(1).atStartOfDay(CHINA).toEpochSecond();
    }

    boolean matches(Video video) {
        String metadata = video.getTitle() + "\n" + video.getDescription();
        if (!metadata.contains(location)) return false;
        boolean category = imaxCinema() ? IMAX.matcher(metadata).find() && CINEMA.matcher(metadata).find()
                : topic.equals("网咖") ? CAFE_TITLE.matcher(metadata).find() : ReportSummary.mentionsTopic(metadata, topic);
        Long published = video.getPubdate();
        return category && (year == null || published != null && published > 0
                && Instant.ofEpochSecond(published).atZone(CHINA).getYear() == year);
    }

    String label() {
        return location + (year == null ? "" : " " + year + " 年") + "的" + topic;
    }
}
