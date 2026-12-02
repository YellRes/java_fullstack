package com.yellres.biliscout.service;

import com.yellres.biliscout.bilibili.BilibiliClient;
import com.yellres.biliscout.exception.BilibiliApiException;
import com.yellres.biliscout.mapper.VideoMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VideoSearchCacheTest {
    private final BilibiliClient bili = mock(BilibiliClient.class);
    private final VideoMapper mapper = mock(VideoMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, String> entries = new HashMap<>();
    private ValueOperations<String, String> values;
    private final VideoService service = new VideoService(bili, mapper, redis, json, true);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void mockRedis() {
        values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> entries.get(call.getArgument(0)));
        doAnswer(call -> {
            entries.put(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(values).set(anyString(), anyString(), eq(Duration.ofMinutes(5)));
    }

    @Test
    void reusesNormalizedQueryWithSamePageAndDateOnly() {
        when(bili.search(eq("侧睡 枕头"), anyInt(), anyLong())).thenReturn(json.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD","title":"枕头实测","pubdate":1700000000}]}}
                """));
        service.searchAndSave(" 侧睡   枕头 ", 1, 0);
        var hit = service.searchAndSave("侧睡 枕头", 1, 0).getFirst();
        assertEquals("BV1xx411c7mD", hit.getBvid());
        assertEquals("枕头实测", hit.getTitle());
        assertEquals(1700000000L, hit.getPubdate());
        service.searchAndSave("侧睡 枕头", 2, 0);
        service.searchAndSave("侧睡 枕头", 1, 1699999999L);
        verify(bili).search("侧睡 枕头", 1, 0);
        verify(bili).search("侧睡 枕头", 2, 0);
        verify(bili).search("侧睡 枕头", 1, 1699999999L);
        verify(mapper, times(4)).upsert(any());
        assertEquals(3, entries.size());
    }

    @Test
    void doesNotCacheErrorsOrEmptyPages() {
        when(bili.search("枕头", 1, 0)).thenReturn(json.readTree("""
                {"code":0,"data":{"result":[]}}
                """), json.readTree("""
                {"code":-412}
                """));
        assertEquals(0, service.searchAndSave("枕头").size());
        assertThrows(BilibiliApiException.class, () -> service.searchAndSave("枕头"));
        assertEquals(0, entries.size());
    }

    @Test
    void usesLiveResultsWhenRedisIsUnavailable() {
        when(redis.opsForValue()).thenThrow(new IllegalStateException("offline"));
        when(bili.search("枕头", 1, 0)).thenReturn(json.readTree("""
                {"code":0,"data":{"result":[{"bvid":"BV1xx411c7mD"}]}}
                """));
        assertEquals(1, service.searchAndSave("枕头").size());
        verify(mapper).upsert(any());
    }
}
