package com.smartreading.bookpipeline.controller;

import com.smartreading.bookpipeline.dto.BookPipelineBuildResult;
import com.smartreading.bookpipeline.service.BookStructureService;
import com.smartreading.util.ApiResponse;
import com.smartreading.util.SessionUtil;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/book-pipeline")
public class BookStructureController {

    private final BookStructureService bookStructureService;

    public BookStructureController(BookStructureService bookStructureService) {
        this.bookStructureService = bookStructureService;
    }

    @PostMapping("/build/{bookId}/")
    public ApiResponse<Map<String, Object>> build(@PathVariable("bookId") Long bookId, HttpSession session) {
        Long userId = SessionUtil.getUserId(session);
        if (userId == null) {
            return ApiResponse.error(401, "请先登录");
        }

        try {
            BookPipelineBuildResult result = bookStructureService.rebuildBookStructure(userId, bookId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("book_id", result.getBookId());
            data.put("chapter_count", result.getChapterCount());
            data.put("chunk_count", result.getChunkCount());
            data.put("vector_count", result.getVectorCount());
            data.put("retrieval_chunk_count", result.getRetrievalChunkCount());
            data.put("retrieval_vector_count", result.getRetrievalVectorCount());
            data.put("elapsed_ms", result.getElapsedMs());
            return ApiResponse.ok("分层与向量化完成", data);
        } catch (NoSuchElementException ex) {
            return ApiResponse.error(404, ex.getMessage());
        } catch (IllegalArgumentException ex) {
            return ApiResponse.error(403, ex.getMessage());
        } catch (Exception ex) {
            return ApiResponse.error(500, "分层与向量化失败: " + ex.getMessage());
        }
    }
}
