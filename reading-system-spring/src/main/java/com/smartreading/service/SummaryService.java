package com.smartreading.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartreading.bookpipeline.entity.ChapterEntity;
import com.smartreading.bookpipeline.entity.ChunkEntity;
import com.smartreading.bookpipeline.repository.ChapterRepository;
import com.smartreading.bookpipeline.repository.ChunkRepository;
import com.smartreading.dto.SummaryRequest;
import com.smartreading.dto.SummaryResponse;
import com.smartreading.entity.BookEntity;
import com.smartreading.entity.SummaryChunkRecordEntity;
import com.smartreading.entity.SummaryEntity;
import com.smartreading.repository.BookRepository;
import com.smartreading.repository.SummaryRepository;
import com.smartreading.util.ApiResponse;
import com.smartreading.util.SessionUtil;
import jakarta.servlet.http.HttpSession;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class SummaryService {

    private final SummaryRepository summaryRepository;
    private final BookRepository bookRepository;
    private final ChapterRepository chapterRepository;
    private final ChunkRepository chunkRepository;
    private final SummaryChunkRecordService summaryChunkRecordService;

    @Value("${summary.model.path:}")
    private String modelPath;

    @Value("${summary.python.script.path:}")
    private String pythonScriptPath;

    @Value("${summary.python.executable:python}")
    private String pythonExecutable;

    @Value("${summary.python.timeout.seconds:1800}")
    private long pythonTimeoutSeconds;

    private final Semaphore pythonSummaryPermit = new Semaphore(1, true);
    private final Semaphore bookSummaryPermit = new Semaphore(1, true);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final Map<String, SummaryTaskState> bookTasks = new ConcurrentHashMap<>();
    private final Map<String, String> runningBookTaskByCacheKey = new ConcurrentHashMap<>();

    public SummaryService(
            SummaryRepository summaryRepository,
            BookRepository bookRepository,
            ChapterRepository chapterRepository,
            ChunkRepository chunkRepository,
            SummaryChunkRecordService summaryChunkRecordService
    ) {
        this.summaryRepository = summaryRepository;
        this.bookRepository = bookRepository;
        this.chapterRepository = chapterRepository;
        this.chunkRepository = chunkRepository;
        this.summaryChunkRecordService = summaryChunkRecordService;
    }

    @Transactional
    public ApiResponse<SummaryResponse> generateTextSummary(SummaryRequest request, HttpSession session) {
        try {
            Long userId = requireUserId(session);
            if (request.getContent() == null || request.getContent().trim().isEmpty()) {
                return ApiResponse.error("Content cannot be empty");
            }
            SummaryResponse response = callPythonService("text", request);
            if (!Boolean.TRUE.equals(response.getSuccess())) {
                return ApiResponse.error(response.getError());
            }
            SummaryEntity entity = buildSummaryEntity(request, response, "text", userId, null, null);
            summaryRepository.save(entity);
            return ApiResponse.success(response);
        } catch (Exception e) {
            log.error("Error generating text summary", e);
            return ApiResponse.error("Failed to generate summary: " + e.getMessage());
        }
    }

    @Transactional
    public ApiResponse<SummaryResponse> generateChapterSummary(SummaryRequest request, HttpSession session) {
        try {
            Long userId = requireUserId(session);
            ResolvedInput resolved = resolveForMode("chapter", request, userId);
            if (!isRegenerate(request)) {
                Optional<SummaryEntity> cached = findCachedSummary(
                        userId.intValue(),
                        "chapter",
                        normalizeSummaryMode(request.getSummaryMode()),
                        normalizeSummaryProfile(request.getProfile()),
                        resolved.bookId(),
                        resolved.chapterId(),
                        resolved.sourceHash()
                );
                if (cached.isPresent()) {
                    return ApiResponse.success(toSummaryResponse(cached.get()));
                }
            }

            SummaryResponse response = callPythonService("chapter", request, resolved.jsonInput());
            if (!Boolean.TRUE.equals(response.getSuccess())) {
                return ApiResponse.error(response.getError());
            }

            String traceId = UUID.randomUUID().toString();
            persistChunkQualityRecords(null, response, request, userId, traceId, "generated");
            SummaryEntity entity = buildSummaryEntity(request, response, "chapter", userId, resolved.sourceHash(), resolved.paramsJson());
            entity.setBookId(resolved.bookId());
            entity.setChapterId(resolved.chapterId());
            summaryRepository.save(entity);
            persistChunkQualityRecords(entity, response, request, userId, traceId, "linked");
            return ApiResponse.success(response);
        } catch (Exception e) {
            log.error("Error generating chapter summary", e);
            return ApiResponse.error("Failed to generate chapter summary: " + e.getMessage());
        }
    }

    @Transactional
    public ApiResponse<SummaryResponse> generateBookSummary(SummaryRequest request, HttpSession session) {
        try {
            Long userId = requireUserId(session);
            ResolvedInput resolved = resolveForMode("book", request, userId);
            if (!isRegenerate(request)) {
                Optional<SummaryEntity> cached = findCachedSummary(
                        userId.intValue(),
                        "book",
                        normalizeSummaryMode(request.getSummaryMode()),
                        normalizeSummaryProfile(request.getProfile()),
                        resolved.bookId(),
                        null,
                        resolved.sourceHash()
                );
                if (cached.isPresent()) {
                    return ApiResponse.success(toSummaryResponse(cached.get()));
                }
            }

            SummaryResponse response = callBookSummaryWithGuard(request, resolved.jsonInput());
            if (!Boolean.TRUE.equals(response.getSuccess())) {
                return ApiResponse.error(response.getError());
            }

            String traceId = UUID.randomUUID().toString();
            persistChunkQualityRecords(null, response, request, userId, traceId, "generated");
            SummaryEntity entity = buildSummaryEntity(request, response, "book", userId, resolved.sourceHash(), resolved.paramsJson());
            entity.setBookId(resolved.bookId());
            summaryRepository.save(entity);
            persistChunkQualityRecords(entity, response, request, userId, traceId, "linked");
            return ApiResponse.success(response);
        } catch (Exception e) {
            log.error("Error generating book summary", e);
            return ApiResponse.error("Failed to generate book summary: " + e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public ApiResponse<Map<String, Object>> startBookSummaryTask(SummaryRequest request, HttpSession session) {
        try {
            Long userId = requireUserId(session);
            ResolvedInput resolved = resolveForMode("book", request, userId);
            String mode = normalizeSummaryMode(request.getSummaryMode());
            String profile = normalizeSummaryProfile(request.getProfile());

            if (!isRegenerate(request)) {
                Optional<SummaryEntity> cached = findCachedSummary(
                        userId.intValue(),
                        "book",
                        mode,
                        profile,
                        resolved.bookId(),
                        null,
                        resolved.sourceHash()
                );
                if (cached.isPresent()) {
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("taskId", null);
                    data.put("status", "SUCCESS");
                    data.put("cached", true);
                    data.put("result", toSummaryResponse(cached.get()));
                    return ApiResponse.success(data);
                }
            }

            String dedupKey = userId + ":" + resolved.bookId() + ":" + resolved.sourceHash() + ":" + mode + ":" + profile;
            String existingTaskId = runningBookTaskByCacheKey.get(dedupKey);
            if (existingTaskId != null) {
                SummaryTaskState existing = bookTasks.get(existingTaskId);
                if (existing != null) {
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("taskId", existingTaskId);
                    data.put("status", existing.getStatus());
                    data.put("cached", false);
                    data.put("startedAt", existing.getStartedAt());
                    return ApiResponse.success(data);
                }
            }

            String taskId = UUID.randomUUID().toString();
            SummaryTaskState state = new SummaryTaskState();
            state.setTaskId(taskId);
            state.setUserId(userId.intValue());
            state.setBookId(resolved.bookId());
            state.setStatus("PENDING");
            state.setStartedAt(LocalDateTime.now());
            bookTasks.put(taskId, state);
            runningBookTaskByCacheKey.put(dedupKey, taskId);

            CompletableFuture.runAsync(() -> runBookSummaryTask(taskId, request, resolved, userId, dedupKey));

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("taskId", taskId);
            data.put("status", "PENDING");
            data.put("cached", false);
            return ApiResponse.success(data);
        } catch (Exception e) {
            log.error("Failed to start async book summary task", e);
            return ApiResponse.error("Failed to start book summary task: " + e.getMessage());
        }
    }

    public ApiResponse<Map<String, Object>> getBookSummaryTask(String taskId, HttpSession session) {
        try {
            Long userId = requireUserId(session);
            SummaryTaskState state = bookTasks.get(taskId);
            if (state == null || !Objects.equals(state.getUserId(), userId.intValue())) {
                return ApiResponse.error(404, "Task not found");
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("taskId", state.getTaskId());
            data.put("status", state.getStatus());
            data.put("error", state.getError());
            data.put("startedAt", state.getStartedAt());
            data.put("finishedAt", state.getFinishedAt());
            data.put("result", state.getResult());
            return ApiResponse.success(data);
        } catch (Exception e) {
            log.error("Failed to fetch async book summary task", e);
            return ApiResponse.error("Failed to fetch task: " + e.getMessage());
        }
    }

    private void runBookSummaryTask(String taskId, SummaryRequest request, ResolvedInput resolved, Long userId, String dedupKey) {
        SummaryTaskState state = bookTasks.get(taskId);
        if (state == null) {
            return;
        }
        state.setStatus("RUNNING");
        try {
            SummaryResponse response = callBookSummaryWithGuard(request, resolved.jsonInput());
            if (!Boolean.TRUE.equals(response.getSuccess())) {
                state.setStatus("FAILED");
                state.setError(response.getError());
                state.setFinishedAt(LocalDateTime.now());
                return;
            }

            String traceId = UUID.randomUUID().toString();
            persistChunkQualityRecords(null, response, request, userId, traceId, "generated");
            SummaryEntity entity = buildSummaryEntity(request, response, "book", userId, resolved.sourceHash(), resolved.paramsJson());
            entity.setBookId(resolved.bookId());
            summaryRepository.save(entity);
            persistChunkQualityRecords(entity, response, request, userId, traceId, "linked");

            state.setStatus("SUCCESS");
            state.setResult(response);
            state.setFinishedAt(LocalDateTime.now());
        } catch (Exception ex) {
            log.error("Async book summary task failed: {}", taskId, ex);
            state.setStatus("FAILED");
            state.setError(ex.getMessage());
            state.setFinishedAt(LocalDateTime.now());
        } finally {
            runningBookTaskByCacheKey.remove(dedupKey);
        }
    }

    public ApiResponse<SummaryResponse> analyzeText(SummaryRequest request) {
        try {
            if (request.getContent() == null || request.getContent().trim().isEmpty()) {
                return ApiResponse.error("Content cannot be empty");
            }
            SummaryResponse response = callPythonService("analyze", request);
            if (!Boolean.TRUE.equals(response.getSuccess())) {
                return ApiResponse.error(response.getError());
            }
            return ApiResponse.success(response);
        } catch (Exception e) {
            log.error("Error analyzing text", e);
            return ApiResponse.error("Failed to analyze text: " + e.getMessage());
        }
    }

    public ApiResponse<List<SummaryEntity>> getUserSummaries(HttpSession session, Integer page, Integer size) {
        try {
            Long userId = requireUserId(session);
            return ApiResponse.success(summaryRepository.findByUserId(userId.intValue()));
        } catch (Exception e) {
            log.error("Error fetching user summaries", e);
            return ApiResponse.error("Failed to fetch summaries");
        }
    }

    public ApiResponse<List<SummaryEntity>> getBookSummaries(Integer bookId) {
        try {
            return ApiResponse.success(summaryRepository.findByBookId(bookId));
        } catch (Exception e) {
            log.error("Error fetching book summaries", e);
            return ApiResponse.error("Failed to fetch book summaries");
        }
    }

    public ApiResponse<SummaryResponse> getLatestChapterSummary(HttpSession session, Integer bookId, Integer chapterId) {
        try {
            Long userId = requireUserId(session);
            List<SummaryEntity> list = summaryRepository.findLatestChapterSummary(userId.intValue(), bookId, chapterId);
            if (list == null || list.isEmpty()) {
                return ApiResponse.error(404, "No chapter summary found");
            }
            return ApiResponse.success(toSummaryResponse(list.get(0)));
        } catch (Exception e) {
            log.error("Error fetching latest chapter summary", e);
            return ApiResponse.error("Failed to fetch latest chapter summary");
        }
    }

    public ApiResponse<SummaryResponse> getLatestBookSummary(HttpSession session, Integer bookId) {
        try {
            Long userId = requireUserId(session);
            List<SummaryEntity> list = summaryRepository.findLatestBookSummary(userId.intValue(), bookId);
            if (list == null || list.isEmpty()) {
                return ApiResponse.error(404, "No book summary found");
            }
            return ApiResponse.success(toSummaryResponse(list.get(0)));
        } catch (Exception e) {
            log.error("Error fetching latest book summary", e);
            return ApiResponse.error("Failed to fetch latest book summary");
        }
    }

    public ApiResponse<SummaryEntity> getChapterSummary(Integer chapterId) {
        try {
            List<SummaryEntity> summaries = summaryRepository.findByChapterId(chapterId);
            if (summaries.isEmpty()) {
                return ApiResponse.error("No summary found for this chapter");
            }
            summaries.sort((a, b) -> b.getCreateTime().compareTo(a.getCreateTime()));
            return ApiResponse.success(summaries.get(0));
        } catch (Exception e) {
            log.error("Error fetching chapter summary", e);
            return ApiResponse.error("Failed to fetch chapter summary");
        }
    }

    @Transactional
    public ApiResponse<Void> rateSummary(Integer summaryId, Integer rating, String comment) {
        try {
            Optional<SummaryEntity> optional = summaryRepository.findById(summaryId);
            if (optional.isEmpty()) {
                return ApiResponse.error("Summary not found");
            }
            SummaryEntity entity = optional.get();
            entity.setRating(rating);
            entity.setUserComment(comment);
            entity.setIsUseful(rating != null && rating >= 4);
            summaryRepository.save(entity);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("Error rating summary", e);
            return ApiResponse.error("Failed to rate summary");
        }
    }

    @Transactional
    public ApiResponse<Void> deleteSummary(Integer summaryId) {
        try {
            summaryRepository.deleteById(summaryId);
            return ApiResponse.success(null);
        } catch (Exception e) {
            log.error("Error deleting summary", e);
            return ApiResponse.error("Failed to delete summary");
        }
    }

    public ApiResponse<List<SummaryEntity>> searchSummaries(HttpSession session, String keyword) {
        try {
            Long userId = requireUserId(session);
            return ApiResponse.success(summaryRepository.searchByKeyword(userId.intValue(), keyword));
        } catch (Exception e) {
            log.error("Error searching summaries", e);
            return ApiResponse.error("Failed to search summaries");
        }
    }

    private Long requireUserId(HttpSession session) {
        Long userId = SessionUtil.getUserId(session);
        if (userId == null) {
            throw new IllegalStateException("User not logged in");
        }
        return userId;
    }

    private SummaryResponse callBookSummaryWithGuard(SummaryRequest request, String jsonInput) throws Exception {
        boolean acquired = bookSummaryPermit.tryAcquire(1, TimeUnit.SECONDS);
        if (!acquired) {
            throw new IllegalStateException("Another book summary job is running. Please retry in a moment.");
        }
        try {
            return callPythonService("book", request, jsonInput, false, null);
        } finally {
            bookSummaryPermit.release();
        }
    }

    private SummaryResponse callPythonService(String mode, SummaryRequest request) throws Exception {
        String jsonInput = buildJsonInput(request, mode);
        return callPythonService(mode, request, jsonInput, false, null);
    }

    private SummaryResponse callPythonService(String mode, SummaryRequest request, String jsonInput) throws Exception {
        return callPythonService(mode, request, jsonInput, false, null);
    }

    private SummaryResponse callPythonService(
            String mode,
            SummaryRequest request,
            String jsonInput,
            boolean forceCpu,
            Integer overrideBatchSize
    ) throws Exception {
        boolean acquired = pythonSummaryPermit.tryAcquire(5, TimeUnit.SECONDS);
        if (!acquired) {
            throw new IllegalStateException("Another summary job is running. Please retry in a moment.");
        }
        try {
            List<String> command = new ArrayList<>();
            command.add(pythonExecutable);
            command.add(pythonScriptPath);
            command.add("--json-output");
            if (overrideBatchSize != null && overrideBatchSize > 0) {
                command.add("--batch-size");
                command.add(String.valueOf(overrideBatchSize));
            }
            if (forceCpu) {
                command.add("--force-cpu");
            }
            if (modelPath != null && !modelPath.isEmpty()) {
                command.add("--model-dir");
                command.add(modelPath);
            }

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            if (forceCpu) {
                pb.environment().put("CUDA_VISIBLE_DEVICES", "");
            }

            Process process = pb.start();
            try (OutputStream os = process.getOutputStream();
                 OutputStreamWriter osw = new OutputStreamWriter(os, StandardCharsets.UTF_8);
                 BufferedWriter bw = new BufferedWriter(osw)) {
                bw.write(jsonInput);
                bw.flush();
            }

            String output = readProcessOutput(process);
            boolean finished = process.waitFor(pythonTimeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new RuntimeException("Python script execution timeout");
            }
            int exitCode = process.exitValue();
            SummaryResponse parsed = tryParseSummaryResponse(output);
            if (exitCode != 0) {
                // Some Windows/Python runs may return non-zero even after emitting a valid JSON response.
                // In that case, prefer the explicit model response.
                if (parsed != null && Boolean.TRUE.equals(parsed.getSuccess())) {
                    log.warn("Python exited with non-zero code {}, but returned success payload. mode={}", exitCode, mode);
                    return parsed;
                }
                if (exitCode == -1073741819) {
                    throw new RuntimeException("Python script crashed with access violation (code -1073741819). "
                            + "Please retry and avoid concurrent summary requests. Raw output: " + output);
                }
                throw new RuntimeException("Python script exited with code " + exitCode + ": " + output);
            }
            if (parsed != null) {
                return parsed;
            }
            throw new RuntimeException("Python output is not valid JSON: " + output);
        } finally {
            pythonSummaryPermit.release();
        }
    }

    private SummaryResponse tryParseSummaryResponse(String output) {
        if (output == null || output.isBlank()) {
            return null;
        }
        try {
            return OBJECT_MAPPER.readValue(output, SummaryResponse.class);
        } catch (Exception ignored) {
            return null;
        }
    }

    private String readProcessOutput(Process process) throws IOException {
        StringBuilder output = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                output.append(line).append("\n");
            }
        }
        return output.toString().trim();
    }

    private ResolvedInput resolveForMode(String mode, SummaryRequest request, Long userId) throws Exception {
        SummaryRequest working = request;
        Integer bookId = request.getBookId();
        Integer chapterId = request.getChapterId();
        if ("chapter".equals(mode)) {
            ChapterEntity chapter = resolveChapter(request);
            chapterId = Math.toIntExact(chapter.getId());
            bookId = Math.toIntExact(chapter.getBook().getId());
            if (!bookRepository.existsByIdAndUser_Id(chapter.getBook().getId(), userId)) {
                throw new IllegalStateException("Book not found or no permission");
            }
            working = copyRequest(request);
            working.setBookId(bookId);
            working.setChapterId(chapterId);
            working.setChapterNo(chapter.getChapterNo());
        } else if ("book".equals(mode)) {
            if (request.getBookId() == null && (request.getChapters() == null || request.getChapters().isEmpty())) {
                throw new IllegalArgumentException("bookId or chapters cannot be empty");
            }
            if (request.getBookId() != null && !bookRepository.existsByIdAndUser_Id(Long.valueOf(request.getBookId()), userId)) {
                throw new IllegalStateException("Book not found or no permission");
            }
        }
        String jsonInput = buildJsonInput(working, mode);
        String paramsJson = buildParamsJson(working, mode);
        String sourceHash = sha256Base64(mode + "::" + normalizeSummaryMode(working.getSummaryMode()) + "::"
                + normalizeSummaryProfile(working.getProfile()) + "::" + jsonInput);
        return new ResolvedInput(working, bookId, chapterId, jsonInput, paramsJson, sourceHash);
    }

    private String buildJsonInput(SummaryRequest request, String mode) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("mode", mode);
        input.put("summary_mode", normalizeSummaryMode(request.getSummaryMode()));
        input.put("profile", normalizeSummaryProfile(request.getProfile()));

        switch (mode) {
            case "text" -> {
                input.put("text", request.getContent());
                input.put("title", request.getTitle() != null ? request.getTitle() : "");
                if (request.getMaxLength() != null) {
                    input.put("max_length", request.getMaxLength());
                }
            }
            case "chapter" -> {
                if (request.getChapterId() != null || request.getBookId() != null) {
                    input.putAll(buildChapterPayload(request));
                } else {
                    input.put("content", request.getContent());
                    input.put("title", request.getTitle() != null ? request.getTitle() : "");
                }
            }
            case "book" -> {
                if (request.getBookId() != null) {
                    BookEntity book = bookRepository.findById(Long.valueOf(request.getBookId()))
                            .orElseThrow(() -> new NoSuchElementException("Book not found"));
                    input.put("bookId", book.getId());
                    input.put("title", book.getBookName());
                    input.put("chapters", buildChaptersPayload(book));
                } else {
                    input.put("chapters", buildRequestChaptersPayload(request));
                    input.put("title", request.getTitle() != null ? request.getTitle() : "");
                }
            }
            case "analyze" -> {
                input.put("text", request.getContent());
                input.put("return_chunks", request.getReturnChunks() != null && request.getReturnChunks());
            }
            default -> throw new IllegalArgumentException("Unsupported mode: " + mode);
        }
        return OBJECT_MAPPER.writeValueAsString(input);
    }

    private Map<String, Object> buildChapterPayload(SummaryRequest request) {
        ChapterEntity chapter = resolveChapter(request);
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("chapterId", chapter.getId());
        input.put("chapterNo", chapter.getChapterNo());
        input.put("title", chapter.getChapterTitle());
        input.put("chunks", buildChunksPayload(chapter));
        return input;
    }

    private ChapterEntity resolveChapter(SummaryRequest request) {
        if (request.getChapterId() != null) {
            return chapterRepository.findById(Long.valueOf(request.getChapterId()))
                    .orElseThrow(() -> new NoSuchElementException("Chapter not found"));
        }
        if (request.getBookId() == null || request.getChapterNo() == null) {
            throw new IllegalArgumentException("chapterId or bookId+chapterNo is required");
        }
        BookEntity book = bookRepository.findById(Long.valueOf(request.getBookId()))
                .orElseThrow(() -> new NoSuchElementException("Book not found"));
        return chapterRepository.findByBookOrderByChapterNoAsc(book).stream()
                .filter(item -> Objects.equals(item.getChapterNo(), request.getChapterNo()))
                .findFirst()
                .orElseThrow(() -> new NoSuchElementException("Chapter not found"));
    }

    private List<Map<String, Object>> buildChaptersPayload(BookEntity book) {
        List<Map<String, Object>> chapters = new ArrayList<>();
        for (ChapterEntity chapter : chapterRepository.findByBookOrderByChapterNoAsc(book)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chapterId", chapter.getId());
            item.put("chapterNo", chapter.getChapterNo());
            item.put("chapterTitle", chapter.getChapterTitle());
            item.put("chunks", buildChunksPayload(chapter));
            chapters.add(item);
        }
        return chapters;
    }

    private List<Map<String, Object>> buildChunksPayload(ChapterEntity chapter) {
        List<Map<String, Object>> chunks = new ArrayList<>();
        for (ChunkEntity chunk : chunkRepository.findByChapterOrderByChunkNoAsc(chapter)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chunkId", chunk.getId());
            item.put("chunkNo", chunk.getChunkNo());
            item.put("tokenCount", chunk.getTokenCount());
            item.put("chunkContent", chunk.getChunkContent());
            item.put("charStart", chunk.getCharStart());
            item.put("charEnd", chunk.getCharEnd());
            chunks.add(item);
        }
        return chunks;
    }

    private List<Map<String, Object>> buildRequestChaptersPayload(SummaryRequest request) {
        List<Map<String, Object>> chapters = new ArrayList<>();
        if (request.getChapters() == null) {
            return chapters;
        }
        int chapterNo = 1;
        for (SummaryRequest.ChapterDto chapter : request.getChapters()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("chapterNo", chapterNo);
            item.put("chapterTitle", chapter.getTitle());
            Map<String, Object> chunk = new LinkedHashMap<>();
            chunk.put("chunkNo", 1);
            chunk.put("chunkContent", chapter.getContent());
            chunk.put("tokenCount", 0);
            item.put("chunks", List.of(chunk));
            chapters.add(item);
            chapterNo++;
        }
        return chapters;
    }

    private String buildParamsJson(SummaryRequest request, String mode) {
        try {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("mode", mode);
            params.put("scope", normalizeSummaryScope(request.getScope(), mode));
            params.put("summaryMode", normalizeSummaryMode(request.getSummaryMode()));
            params.put("profile", normalizeSummaryProfile(request.getProfile()));
            params.put("maxLength", request.getMaxLength());
            return OBJECT_MAPPER.writeValueAsString(params);
        } catch (Exception e) {
            return "{}";
        }
    }

    private Optional<SummaryEntity> findCachedSummary(
            Integer userId,
            String scope,
            String mode,
            String profile,
            Integer bookId,
            Integer chapterId,
            String sourceHash
    ) {
        List<SummaryEntity> candidates = summaryRepository.findCachedCandidates(
                userId, scope, mode, profile, bookId, chapterId, sourceHash
        );
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(candidates.get(0));
    }

    private SummaryEntity buildSummaryEntity(
            SummaryRequest request,
            SummaryResponse response,
            String scope,
            Long userId,
            String sourceHash,
            String paramsJson
    ) {
        return SummaryEntity.builder()
                .userId(Math.toIntExact(userId))
                .bookId(request.getBookId())
                .chapterId(request.getChapterId())
                .summaryScope(normalizeSummaryScope(request.getScope(), scope))
                .summaryMode(normalizeSummaryMode(request.getSummaryMode()))
                .profile(normalizeSummaryProfile(request.getProfile()))
                .title(request.getTitle())
                .originalContent(truncateContent(request.getContent(), 500))
                .summaryContent(response.getSummary())
                .originalLength(response.getOriginalLength())
                .summaryLength(response.getSummaryLength())
                .compressionRatio(response.getCompressionRatio())
                .keysentences(serializeKeysentences(response.getKeysentences()))
                .sourceHash(sourceHash)
                .modelName(modelPath)
                .paramsJson(paramsJson)
                .status("SUCCESS")
                .isUseful(false)
                .rating(0)
                .build();
    }

    private SummaryResponse toSummaryResponse(SummaryEntity entity) {
        return SummaryResponse.builder()
                .success(true)
                .error(null)
                .title(entity.getTitle())
                .summary(entity.getSummaryContent())
                .summaryLength(entity.getSummaryLength())
                .originalLength(entity.getOriginalLength())
                .compressionRatio(entity.getCompressionRatio())
                .keysentences(List.of())
                .build();
    }

    private String normalizeSummaryScope(String scope, String fallbackType) {
        String raw = scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT);
        if ("chunk".equals(raw) || "chapter".equals(raw) || "book".equals(raw)) {
            return raw;
        }
        String fallback = fallbackType == null ? "" : fallbackType.trim().toLowerCase(Locale.ROOT);
        if ("chapter".equals(fallback) || "book".equals(fallback)) {
            return fallback;
        }
        return "chunk";
    }

    private String normalizeSummaryMode(String mode) {
        String raw = mode == null ? "" : mode.trim().toLowerCase(Locale.ROOT);
        return "fast".equals(raw) ? "fast" : "quality";
    }

    private String normalizeSummaryProfile(String profile) {
        String raw = profile == null ? "" : profile.trim().toLowerCase(Locale.ROOT);
        if ("fast".equals(raw) || "balanced".equals(raw) || "quality".equals(raw)) {
            return raw;
        }
        return "balanced";
    }

    private boolean isRegenerate(SummaryRequest request) {
        return Boolean.TRUE.equals(request.getRegenerate());
    }

    private String truncateContent(String content, int maxLength) {
        if (content == null) {
            return null;
        }
        return content.length() > maxLength ? content.substring(0, maxLength) + "..." : content;
    }

    private String serializeKeysentences(List<String> keysentences) {
        try {
            return OBJECT_MAPPER.writeValueAsString(keysentences != null ? keysentences : new ArrayList<>());
        } catch (Exception e) {
            log.error("Error serializing keysentences", e);
            return "[]";
        }
    }

    private String sha256Base64(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to hash summary source", e);
        }
    }

    private SummaryRequest copyRequest(SummaryRequest request) {
        SummaryRequest copy = new SummaryRequest();
        copy.setType(request.getType());
        copy.setScope(request.getScope());
        copy.setSummaryMode(request.getSummaryMode());
        copy.setProfile(request.getProfile());
        copy.setContent(request.getContent());
        copy.setTitle(request.getTitle());
        copy.setBookId(request.getBookId());
        copy.setChapterId(request.getChapterId());
        copy.setChapterNo(request.getChapterNo());
        copy.setChunkId(request.getChunkId());
        copy.setChapters(request.getChapters());
        copy.setMaxLength(request.getMaxLength());
        copy.setReturnChunks(request.getReturnChunks());
        copy.setRegenerate(request.getRegenerate());
        return copy;
    }

    private void persistChunkQualityRecords(
            SummaryEntity summaryEntity,
            SummaryResponse response,
            SummaryRequest request,
            Long userId,
            String traceId,
            String stage
    ) {
        try {
            if (userId == null || response == null || response.getChunks() == null) {
                return;
            }
            List<SummaryResponse.ChunkSummary> chunkSummaries = response.getChunks().getChunkSummaries();
            if (chunkSummaries == null || chunkSummaries.isEmpty()) {
                return;
            }
            List<SummaryChunkRecordEntity> records = new ArrayList<>();
            int order = 1;
            for (SummaryResponse.ChunkSummary item : chunkSummaries) {
                if (item == null) {
                    order++;
                    continue;
                }
                String text = item.getSummary() == null ? "" : item.getSummary().trim();
                if (text.isEmpty()) {
                    order++;
                    continue;
                }
                records.add(SummaryChunkRecordEntity.builder()
                        .summaryRecordId(summaryEntity == null ? null : summaryEntity.getId())
                        .userId(Math.toIntExact(userId))
                        .bookId(summaryEntity != null ? summaryEntity.getBookId() : request.getBookId())
                        .chapterId(summaryEntity != null ? summaryEntity.getChapterId() : request.getChapterId())
                        .summaryScope(summaryEntity != null ? summaryEntity.getSummaryScope() : normalizeSummaryScope(request.getScope(), request.getType()))
                        .summaryMode(summaryEntity != null ? summaryEntity.getSummaryMode() : normalizeSummaryMode(request.getSummaryMode()))
                        .profile(summaryEntity != null ? summaryEntity.getProfile() : normalizeSummaryProfile(request.getProfile()))
                        .chunkId(item.getChunkId())
                        .chunkOrder(order)
                        .traceId(traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId)
                        .stage(stage)
                        .sourceLength(item.getContentLength())
                        .summaryLength(text.length())
                        .summaryContent(text)
                        .build());
                order++;
            }
            if (!records.isEmpty()) {
                summaryChunkRecordService.saveQualityRecords(records);
            }
        } catch (Exception e) {
            log.warn("Persist chunk quality records failed: {}", e.getMessage());
        }
    }

    private record ResolvedInput(
            SummaryRequest request,
            Integer bookId,
            Integer chapterId,
            String jsonInput,
            String paramsJson,
            String sourceHash
    ) {
    }

    @Getter
    @Setter
    public static class SummaryTaskState {
        private String taskId;
        private Integer userId;
        private Integer bookId;
        private String status;
        private String error;
        private SummaryResponse result;
        private LocalDateTime startedAt;
        private LocalDateTime finishedAt;
    }
}
