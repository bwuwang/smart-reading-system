package com.smartreading.controller;

import com.smartreading.dto.SummaryRequest;
import com.smartreading.dto.SummaryResponse;
import com.smartreading.service.AgentService;
import com.smartreading.service.SummaryService;
import com.smartreading.util.ApiResponse;
import com.smartreading.util.SessionUtil;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentService agentService;
    private final SummaryService summaryService;

    public AgentController(AgentService agentService, SummaryService summaryService) {
        this.agentService = agentService;
        this.summaryService = summaryService;
    }

    @PostMapping("/chat/")
    public ApiResponse<Map<String, Object>> chat(@RequestBody Map<String, Object> body, HttpSession session) {
        Long userId = SessionUtil.getUserId(session);
        if (userId == null) {
            return ApiResponse.error(401, "请先登录");
        }

        try {
            Long bookId = toLong(body.get("book_id"));
            String message = body.get("message") == null ? "" : String.valueOf(body.get("message"));
            String module = body.get("module") == null ? "" : String.valueOf(body.get("module"));
            Integer topK = toInt(body.get("top_k"));

            if (isSummaryModule(module, message)) {
                return handleSummaryByAgent(body, session, bookId, message, module);
            }

            Map<String, Object> data = agentService.chat(userId, bookId, message, module, topK);
            return ApiResponse.ok("agent response", data);
        } catch (IllegalArgumentException ex) {
            return ApiResponse.error(400, ex.getMessage());
        } catch (Exception ex) {
            return ApiResponse.error(500, "Agent 调用失败: " + ex.getMessage());
        }
    }

    private ApiResponse<Map<String, Object>> handleSummaryByAgent(Map<String, Object> body,
                                                                  HttpSession session,
                                                                  Long bookId,
                                                                  String message,
                                                                  String requestedModule) {
        if (bookId == null || bookId <= 0) {
            return ApiResponse.error(400, "book_id 无效");
        }

        String scope = resolveSummaryScope(body, message);
        SummaryRequest request = new SummaryRequest();
        request.setType(scope);
        request.setScope(scope);
        request.setBookId(bookId.intValue());
        request.setSummaryMode(toTextOrDefault(body.get("summary_mode"), "quality"));
        request.setProfile(toTextOrDefault(body.get("profile"), "balanced"));

        if ("chapter".equals(scope)) {
            Integer chapterId = toInt(firstNonNull(body.get("chapter_id"), body.get("chapterId")));
            Integer chapterNo = toInt(firstNonNull(body.get("chapter_no"), body.get("chapterNo")));
            if (chapterId != null && chapterId > 0) {
                request.setChapterId(chapterId);
            } else if (chapterNo != null && chapterNo > 0) {
                request.setChapterNo(chapterNo);
            } else {
                return ApiResponse.error(400, "章节摘要需要 chapter_id 或 chapter_no");
            }
        }

        ApiResponse<SummaryResponse> summaryApiResponse = "book".equals(scope)
                ? summaryService.generateBookSummary(request, session)
                : summaryService.generateChapterSummary(request, session);
        if (summaryApiResponse.getCode() != 200 || summaryApiResponse.getData() == null) {
            return ApiResponse.error(summaryApiResponse.getCode(), summaryApiResponse.getMsg());
        }

        SummaryResponse summary = summaryApiResponse.getData();
        String summaryText = safeSummary(scope, summary);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("agent", "reader-agent-v1");
        data.put("requested_module", requestedModule == null ? "" : requestedModule);
        data.put("resolved_module", "summary");
        data.put("summary_scope", scope);
        data.put("book_id", bookId);
        data.put("query", message == null ? "" : message);
        data.put("summary", summaryText);
        data.put("chapterSummary", "chapter".equals(scope) ? summaryText : "");
        data.put("bookSummary", "book".equals(scope) ? summaryText : "");
        data.put("summary_mode", request.getSummaryMode());
        data.put("profile", request.getProfile());
        data.put("results", List.of());
        data.put("input_examples", List.of("生成这章节的摘要", "生成这本书的摘要"));
        data.put("message", "book".equals(scope) ? "全书摘要已生成。" : "章节摘要已生成。");
        return ApiResponse.ok("agent response", data);
    }

    private boolean isSummaryModule(String module, String message) {
        String moduleText = module == null ? "" : module.toLowerCase(Locale.ROOT);
        if (moduleText.contains("summary") || moduleText.contains("摘要")) {
            return true;
        }
        String msg = message == null ? "" : message.replaceAll("\\s+", "");
        return msg.contains("摘要");
    }

    private String resolveSummaryScope(Map<String, Object> body, String message) {
        String explicitScope = toTextOrDefault(firstNonNull(body.get("summary_scope"), body.get("scope")), "");
        String scopeLower = explicitScope.toLowerCase(Locale.ROOT);
        if (scopeLower.contains("book") || scopeLower.contains("全书") || scopeLower.contains("本书")) {
            return "book";
        }
        if (scopeLower.contains("chapter") || scopeLower.contains("章节") || scopeLower.contains("本章")) {
            return "chapter";
        }

        String msg = message == null ? "" : message.replaceAll("\\s+", "");
        if (msg.contains("这本书") || msg.contains("全书") || msg.contains("整本书") || msg.contains("本书")) {
            return "book";
        }
        return "chapter";
    }

    private String safeSummary(String scope, SummaryResponse response) {
        if (response == null) {
            return "";
        }
        if ("book".equals(scope) && response.getBookSummary() != null && !response.getBookSummary().isBlank()) {
            return response.getBookSummary().trim();
        }
        if (response.getSummary() != null && !response.getSummary().isBlank()) {
            return response.getSummary().trim();
        }
        return "";
    }

    private Object firstNonNull(Object first, Object second) {
        return first != null ? first : second;
    }

    private String toTextOrDefault(Object value, String defaultValue) {
        String text = value == null ? "" : String.valueOf(value).trim();
        return text.isEmpty() ? defaultValue : text;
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
}
