package com.yellres.biliscout.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import com.yellres.biliscout.entity.Video;

@Mapper
public interface VideoMapper {
    @Insert("""
            INSERT INTO video (bvid, title, play_count, like_count, mid, author, description, created_at, updated_at, pubdate)
            VALUES (#{bvid}, #{title}, #{playCount}, #{likeCount}, #{mid}, #{author}, #{description}, #{createdAt}, #{updatedAt}, #{pubdate})
            ON DUPLICATE KEY UPDATE title = VALUES(title),
            play_count = VALUES(play_count),
            like_count = VALUES(like_count),
            mid = VALUES(mid),
            author = VALUES(author),
            updated_at = VALUES(updated_at),
            description = VALUES(description),
            pubdate = VALUES(pubdate)
            """)
    int upsert(Video video);

    @Select("""
            SELECT id, bvid, title, play_count as playCount, like_count as likeCount, mid, author, description, created_at as createdAt, updated_at as updatedAt, pubdate
            FROM video
            WHERE bvid = #{bvid}
            """)
    Video selectByBvid(@Param("bvid") String bvid);

}
