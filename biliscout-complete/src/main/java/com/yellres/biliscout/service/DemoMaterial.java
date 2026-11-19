package com.yellres.biliscout.service;

import com.yellres.biliscout.entity.Video;
import com.yellres.biliscout.service.ResearchData.Comment;
import com.yellres.biliscout.service.ResearchData.Cue;
import com.yellres.biliscout.service.ResearchData.Material;
import java.util.List;

final class DemoMaterial {
    record Example(Video video, Material material, boolean ad) {}

    static List<Example> forQuestion(String question) {
        if (question.contains("咖啡")) return List.of(
                sample(5, "手冲咖啡的研磨对比", "示例视频用同一种豆子比较研磨粗细，并记录冲煮时间和口感。",
                        "示例作者建议只调整一个变量，记录豆量和水量再比较。", false),
                sample(6, "家用手冲的记录方法", "示例作者每次记录研磨刻度、水温和总时间。",
                        "不同磨豆机的刻度通常无法直接比对。", false));
        if (question.contains("键盘")) return List.of(
                sample(7, "办公室键盘打字测试", "示例作者在相同桌面上比较不同轴体的打字声音。",
                        "测评建议同时留意空格键和回车键。", false),
                sample(8, "键盘布局的取舍", "示例作者保留方向键，同时缩小键盘占用宽度。",
                        "是否需要独立数字区取决于日常输入量。", false));
        return List.of(
                sample(1, "侧睡枕头高度实测", "示例作者比较肩宽和床垫下陷对枕头高度的影响。",
                        "试用时记录侧躺后头部的倾斜和肩膀是否被挤压。", false),
                sample(2, "两种枕芯的支撑差异", "示例作者对比碎料枕和整块枕芯，观察受压后的高度变化。",
                        "可调填充量能帮助逐步比较不同高度。", false),
                sample(3, "枕头品牌合作试用", "本期由示例品牌赞助，购买请使用我的专属返佣链接。",
                        "优惠码限时有效，链接放在简介。", true),
                sample(4, "没有字幕的试用短片", null, null, false));
    }

    private static Example sample(int number, String title, String first, String second, boolean ad) {
        Video video = new Video();
        video.setBvid("BVdemo00000" + number);
        video.setTitle(title);
        video.setMid(0L);
        video.setAuthor("离线样例");
        video.setDescription("虚构演示材料");
        video.setPlayCount(0L);
        video.setLikeCount(0L);
        video.setPubdate(0L);
        List<Cue> cues = first == null ? List.of() : List.of(
                new Cue(1, 15, 22, first), new Cue(1, 38, 47, second));
        return new Example(video, new Material(cues, List.of(
                new Comment("1", 8, "适合记录下来做对照"), new Comment("2", 2, "样例评论"))), ad);
    }
}
