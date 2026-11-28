package com.yellres.biliscout.bilibili;

import com.yellres.biliscout.exception.BilibiliApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Component
public class BilibiliClient {
    private final RestClient api;
    private final RestClient subtitles;
    private Instant blockedUntil = Instant.EPOCH;
    private Instant keyExpires = Instant.EPOCH;
    private WbiKeys keys;

    public BilibiliClient(RestClient.Builder builder, @Value("${bilibili.sessdata:}") String sessdata) {
        var requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(12));

        var base = builder.requestFactory(requestFactory)
                .requestInterceptor(new RateLimitInterceptor())
                .defaultHeader("Referer", "https://www.bilibili.com/")
                .defaultHeader("User-Agent", "BiliScout/1.0 (personal research)");
        subtitles = base.clone().build();
        if (!sessdata.isBlank()) {
            base.defaultHeader("Cookie", "SESSDATA=" + sessdata);
        }
        api = base.baseUrl("https://api.bilibili.com").build();
    }

    public JsonNode fetchNav() {
        return get(api.get().uri("/x/web-interface/nav"), false);
    }

    private static String extractKey(String url) {
        return url.substring(url.lastIndexOf('/') + 1, url.lastIndexOf('.'));
    }

    public synchronized WbiKeys fetchWbiKeys() {
        if (Instant.now().isBefore(keyExpires)) return keys;
        JsonNode image = fetchNav().path("data").path("wbi_img");
        try {
            keys = new WbiKeys(extractKey(image.path("img_url").asString()),
                    extractKey(image.path("sub_url").asString()));
        } catch (RuntimeException e) {
            throw new BilibiliApiException(-1, "未取到 B 站签名信息");
        }
        keyExpires = Instant.now().plus(Duration.ofMinutes(30));
        return keys;
    }

    private Map<String, String> sign(Map<String, String> params) {
        WbiKeys wbi = fetchWbiKeys();
        return WbiSigner.sign(params, Instant.now().getEpochSecond(), wbi.imgKey(), wbi.subKey());
    }

    public JsonNode search(String keyword) {
        return search(keyword, 1);
    }

    public JsonNode search(String keyword, int page) {
        return search(keyword, page, 0);
    }

    // publishedAfter > 0 时让 B 站只返回这之后发布的视频（秒级时间戳）
    public JsonNode search(String keyword, int page, long publishedAfter) {
        var params = new HashMap<>(Map.of("keyword", keyword, "search_type", "video", "page", Integer.toString(page)));
        String uri = "/x/web-interface/wbi/search/type?keyword={keyword}&search_type={search_type}&page={page}";
        if (publishedAfter > 0) {
            params.put("pubtime_begin_s", Long.toString(publishedAfter));
            params.put("pubtime_end_s", Long.toString(Instant.now().getEpochSecond()));
            uri += "&pubtime_begin_s={pubtime_begin_s}&pubtime_end_s={pubtime_end_s}";
        }
        return get(api.get().uri(uri + "&wts={wts}&w_rid={w_rid}", sign(params)), false);
    }

    public JsonNode detail(String bvid) {
        return get(api.get().uri("/x/web-interface/view?bvid={bvid}", bvid), true).path("data");
    }

    public JsonNode tracks(String bvid, long cid) {
        return get(api.get().uri("/x/player/wbi/v2?bvid={bvid}&cid={cid}&wts={wts}&w_rid={w_rid}",
                sign(Map.of("bvid", bvid, "cid", Long.toString(cid)))), true)
                .path("data").path("subtitle").path("subtitles");
    }

    public record CommentPage(JsonNode replies, String nextOffset) {}

    public CommentPage comments(long aid, String offset) {
        var params = new HashMap<>(Map.of("type", "1", "oid", Long.toString(aid), "mode", "3"));
        String uri = "/x/v2/reply/wbi/main?type={type}&oid={oid}&mode={mode}&wts={wts}&w_rid={w_rid}";
        if (!offset.isEmpty()) {
            params.put("pagination_str", JsonNodeFactory.instance.objectNode().put("offset", offset).toString());
            uri += "&pagination_str={pagination_str}";
        }
        JsonNode data = get(api.get().uri(uri, sign(params)), true).path("data");
        JsonNode cursor = data.path("cursor");
        String next = cursor.path("is_end").asBoolean() ? ""
                : cursor.path("pagination_reply").path("next_offset").asString("");
        return new CommentPage(data.path("replies"), next.equals("no-next-offset") ? "" : next);
    }

    public JsonNode subtitle(String url) {
        URI uri = URI.create(url.startsWith("//") ? "https:" + url : url);
        String host = uri.getHost();
        if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || host == null
                || (uri.getPort() != -1 && uri.getPort() != 443)
                || !(host.endsWith(".bilivideo.com") || host.endsWith(".hdslb.com")
                || host.endsWith(".bilibili.com"))) {
            throw new BilibiliApiException(-1, "字幕地址不可用");
        }
        return get(subtitles.get().uri(uri), false).path("body");
    }

    private synchronized JsonNode get(RestClient.RequestHeadersSpec<?> request, boolean checkCode) {
        if (Instant.now().isBefore(blockedUntil)) {
            throw new BilibiliApiException(412, "B 站限制访问，采集已暂停");
        }
        for (int attempt = 0; ; attempt++) {
            try {
                JsonNode body = request.retrieve().body(JsonNode.class);
                if (body == null || !body.isObject()) throw new BilibiliApiException(-1, "B 站响应无效");
                int code = body.path("code").asInt();
                if (code == -352 || code == -412 || code == -799 || code == 412 || code == 429) {
                    throw pause(code);
                }
                if (checkCode && code != 0) throw new BilibiliApiException(code, "B 站接口返回错误");
                return body;
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                if (status == 412 || status == 429 || status == 403) throw pause(status);
                if (status < 500 || attempt >= 1) throw new BilibiliApiException(status, "B 站请求失败");
            } catch (RestClientException e) {
                if (attempt >= 1) throw new BilibiliApiException(-1, "B 站请求超时或响应无效");
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BilibiliApiException(-1, "采集中断");
            }
        }
    }

    private BilibiliApiException pause(int code) {
        blockedUntil = Instant.now().plus(Duration.ofMinutes(15));
        return new BilibiliApiException(412, "B 站限制访问（" + code + "），已暂停 15 分钟");
    }
}
