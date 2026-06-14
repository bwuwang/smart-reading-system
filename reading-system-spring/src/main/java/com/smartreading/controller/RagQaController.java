package com.smartreading.controller;

import com.smartreading.service.AgentService;
import com.smartreading.util.ApiResponse;
import com.smartreading.util.SessionUtil;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/rag-qa")
public class RagQaController {

    private final AgentService agentService;

    public RagQaController(AgentService agentService) {
        this.agentService = agentService;
    }

    @PostMapping({"/ask", "/ask/"})
    public ApiResponse<Map<String, Object>> ask(@RequestBody Map<String, Object> body, HttpSession session) {
        Long userId = SessionUtil.getUserId(session);
        if (userId == null) {
            return ApiResponse.error(401, "请先登录");
        }

        try {
            Long bookId = toLong(body.get("book_id"));
            String question = firstNonBlank(body.get("question"), body.get("message"));
            Integer topK = toInt(body.get("top_k"));
            Boolean qaVerificationEnabled = toBoolean(body.get("qa_verification_enabled"));
            Map<String, Object> data = agentService.chat(userId, bookId, question, "qa", topK, qaVerificationEnabled);
            return ApiResponse.ok("rag qa response", data);
        } catch (IllegalArgumentException ex) {
            return ApiResponse.error(400, ex.getMessage());
        } catch (Exception ex) {
            return ApiResponse.error(500, "RAG QA 调用失败: " + ex.getMessage());
        }
    }

    private String firstNonBlank(Object first, Object second) {
        String a = first == null ? "" : String.valueOf(first).trim();
        if (!a.isBlank()) {
            return a;
        }
        return second == null ? "" : String.valueOf(second).trim();
    }

    private Long toLong(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (Exception ex) {
            return null;
        }
    }

    private Integer toInt(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception ex) {
            return null;
        }
    }

    private Boolean toBoolean(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String text = String.valueOf(value).trim().toLowerCase();
        if ("true".equals(text) || "1".equals(text) || "yes".equals(text) || "on".equals(text)) {
            return true;
        }
        if ("false".equals(text) || "0".equals(text) || "no".equals(text) || "off".equals(text)) {
            return false;
        }
        return null;
    }
}

