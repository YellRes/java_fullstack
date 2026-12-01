package com.yellres.biliscout.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.yellres.biliscout.common.Result;
import com.yellres.biliscout.service.VideoService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.constraints.NotBlank;

import com.yellres.biliscout.entity.Video;
import java.util.List;

@org.springframework.context.annotation.Profile("live")
@RestController
public class VideoController {
    private final VideoService videoService;
    private final AccountController accounts;

    public VideoController(VideoService videoService, AccountController accounts) {
        this.videoService = videoService;
        this.accounts = accounts;
    }

    @PostMapping ("/api/videos/search")
    public ResponseEntity<Result<List<Video>>> search(@NotBlank  @RequestParam("keyword") String keyword, HttpServletRequest request) {
        accounts.requireAccount(request);
        List<Video> videos = videoService.searchAndSave(keyword);

        return ResponseEntity.ok(new Result<>(0, "success", videos));
    }
}
