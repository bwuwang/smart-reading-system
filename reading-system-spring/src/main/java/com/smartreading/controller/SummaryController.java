package com.smartreading.controller;

import com.smartreading.dto.SummaryRequest;
import com.smartreading.dto.SummaryResponse;
import com.smartreading.entity.SummaryEntity;
import com.smartreading.service.SummaryService;
import com.smartreading.util.ApiResponse;
import jakarta.servlet.http.HttpSession;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/summary")
public class SummaryController {

    private final SummaryService summaryService;

    public SummaryController(SummaryService summaryService) {
        this.summaryService = summaryService;
    }

    @PostMapping("/generate/text")
    public ApiResponse<SummaryResponse> generateTextSummary(HttpSession session, @RequestBody SummaryRequest request) {
        return summaryService.generateTextSummary(request, session);
    }

    @PostMapping("/generate/chapter")
    public ApiResponse<SummaryResponse> generateChapterSummary(HttpSession session, @RequestBody SummaryRequest request) {
        return summaryService.generateChapterSummary(request, session);
    }

    @PostMapping("/generate/book")
    public ApiResponse<SummaryResponse> generateBookSummary(HttpSession session, @RequestBody SummaryRequest request) {
        return summaryService.generateBookSummary(request, session);
    }

    @PostMapping("/generate/book/async")
    public ApiResponse<Map<String, Object>> generateBookSummaryAsync(HttpSession session, @RequestBody SummaryRequest request) {
        return summaryService.startBookSummaryTask(request, session);
    }

    @GetMapping("/task/{taskId}")
    public ApiResponse<Map<String, Object>> getSummaryTask(@PathVariable("taskId") String taskId, HttpSession session) {
        return summaryService.getBookSummaryTask(taskId, session);
    }

    @GetMapping("/latest/chapter")
    public ApiResponse<SummaryResponse> getLatestChapterSummary(
            HttpSession session,
            @RequestParam("bookId") Integer bookId,
            @RequestParam("chapterId") Integer chapterId
    ) {
        return summaryService.getLatestChapterSummary(session, bookId, chapterId);
    }

    @GetMapping("/latest/book")
    public ApiResponse<SummaryResponse> getLatestBookSummary(
            HttpSession session,
            @RequestParam("bookId") Integer bookId
    ) {
        return summaryService.getLatestBookSummary(session, bookId);
    }

    @PostMapping("/analyze")
    public ApiResponse<SummaryResponse> analyzeText(@RequestBody SummaryRequest request) {
        return summaryService.analyzeText(request);
    }

    @GetMapping("/history")
    public ApiResponse<List<SummaryEntity>> getUserSummaries(
            HttpSession session,
            @RequestParam(value = "page", defaultValue = "1") Integer page,
            @RequestParam(value = "size", defaultValue = "20") Integer size
    ) {
        return summaryService.getUserSummaries(session, page, size);
    }

    @GetMapping("/book/{bookId}")
    public ApiResponse<List<SummaryEntity>> getBookSummaries(@PathVariable("bookId") Integer bookId) {
        return summaryService.getBookSummaries(bookId);
    }

    @GetMapping("/chapter/{chapterId}")
    public ApiResponse<SummaryEntity> getChapterSummary(@PathVariable("chapterId") Integer chapterId) {
        return summaryService.getChapterSummary(chapterId);
    }

    @PostMapping("/{id}/rate")
    public ApiResponse<Void> rateSummary(
            @PathVariable("id") Integer id,
            @RequestParam("rating") Integer rating,
            @RequestParam(value = "comment", required = false, defaultValue = "") String comment
    ) {
        return summaryService.rateSummary(id, rating, comment);
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> deleteSummary(@PathVariable("id") Integer id) {
        return summaryService.deleteSummary(id);
    }

    @GetMapping("/search")
    public ApiResponse<List<SummaryEntity>> searchSummaries(HttpSession session, @RequestParam("keyword") String keyword) {
        return summaryService.searchSummaries(session, keyword);
    }

    @GetMapping("/health")
    public ApiResponse<String> health() {
        return ApiResponse.success("Summary service is running");
    }
}
