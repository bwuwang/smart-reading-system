package com.smartreading.controller;

import com.smartreading.bookpipeline.dto.BookPipelineBuildResult;
import com.smartreading.bookpipeline.entity.ChapterEntity;
import com.smartreading.bookpipeline.repository.ChapterRepository;
import com.smartreading.bookpipeline.repository.ChunkRepository;
import com.smartreading.bookpipeline.repository.ChunkVectorRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkVectorRepository;
import com.smartreading.bookpipeline.service.BookStructureService;
import com.smartreading.entity.BookEntity;
import com.smartreading.entity.UserBookEntity;
import com.smartreading.entity.UserEntity;
import com.smartreading.entity.UserReadingRecordEntity;
import com.smartreading.entity.UserTrashEntity;
import com.smartreading.repository.BookRepository;
import com.smartreading.repository.SummaryRepository;
import com.smartreading.repository.UserBookRepository;
import com.smartreading.repository.UserReadingRecordRepository;
import com.smartreading.repository.UserRepository;
import com.smartreading.repository.UserTrashRepository;
import com.smartreading.util.ApiResponse;
import com.smartreading.util.SessionUtil;
import jakarta.servlet.http.HttpSession;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
@RequestMapping("/api/book")
public class BookController {
    private final UserRepository userRepository;
    private final BookRepository bookRepository;
    private final UserBookRepository userBookRepository;
    private final UserReadingRecordRepository recordRepository;
    private final UserTrashRepository trashRepository;
    private final ChapterRepository chapterRepository;
    private final ChunkRepository chunkRepository;
    private final ChunkVectorRepository chunkVectorRepository;
    private final RetrievalChunkRepository retrievalChunkRepository;
    private final RetrievalChunkVectorRepository retrievalChunkVectorRepository;
    private final SummaryRepository summaryRepository;
    private final BookStructureService bookStructureService;

    public BookController(UserRepository userRepository,
                          BookRepository bookRepository,
                          UserBookRepository userBookRepository,
                          UserReadingRecordRepository recordRepository,
                          UserTrashRepository trashRepository,
                          ChapterRepository chapterRepository,
                          ChunkRepository chunkRepository,
                          ChunkVectorRepository chunkVectorRepository,
                          RetrievalChunkRepository retrievalChunkRepository,
                          RetrievalChunkVectorRepository retrievalChunkVectorRepository,
                          SummaryRepository summaryRepository,
                          BookStructureService bookStructureService) {
        this.userRepository = userRepository;
        this.bookRepository = bookRepository;
        this.userBookRepository = userBookRepository;
        this.recordRepository = recordRepository;
        this.trashRepository = trashRepository;
        this.chapterRepository = chapterRepository;
        this.chunkRepository = chunkRepository;
        this.chunkVectorRepository = chunkVectorRepository;
        this.retrievalChunkRepository = retrievalChunkRepository;
        this.retrievalChunkVectorRepository = retrievalChunkVectorRepository;
        this.summaryRepository = summaryRepository;
        this.bookStructureService = bookStructureService;
    }

    @PostMapping("/import/")
    public ApiResponse<Map<String, Object>> importBook(
            @RequestParam("book_name") String bookName,
            @RequestParam(value = "author", required = false) String author,
            @RequestParam(value = "category", required = false) String category,
            @RequestParam(value = "publish_time", required = false) String publishTime,
            @RequestParam(value = "cover_url", required = false) String coverUrl,
            @RequestParam(value = "content", required = false) String content,
            @RequestParam(value = "file", required = false) MultipartFile file,
            HttpSession session
    ) throws Exception {
        if (bookName == null || bookName.isBlank()) {
            return ApiResponse.error(400, "book name and content are required");
        }

        if (file != null && !file.isEmpty()) {
            byte[] bytes = file.getBytes();
            content = decodeText(bytes);
        }
        if (content == null || content.isBlank()) {
            return ApiResponse.error(400, "book name and content are required");
        }

        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        String normalizedBookName = bookName.trim();
        String normalizedAuthor = (author == null || author.isBlank()) ? "Unknown" : author.trim();
        String normalizedCategory = (category == null || category.isBlank()) ? "Other" : category.trim();
        String contentHash = sha256Hex(content);

        Optional<Long> existingByHash = bookRepository.findIdByUserIdAndContentHash(uid, contentHash);
        Optional<Long> existingByName = existingByHash.isPresent()
                ? Optional.empty()
                : bookRepository.findFirstIdByUserIdAndBookName(uid, normalizedBookName);

        Optional<Long> existingBookId = existingByHash
                .or(() -> existingByName)
                .filter(id -> id != null && id > 0);
        // Use findById instead of getReferenceById to avoid detached proxy initialization errors.
        BookEntity book = existingBookId
                .flatMap(bookRepository::findById)
                .orElseGet(BookEntity::new);
        boolean isNewBook = book.getId() == null;

        book.setBookName(normalizedBookName);
        book.setAuthor(normalizedAuthor);
        book.setCategory(normalizedCategory);
        book.setContent(content);
        book.setContentHash(contentHash);
        book.setRetrievalIndexStatus("PENDING");
        book.setRetrievalIndexMessage("等待构建检索chunk...");
        book.setRetrievalIndexUpdatedAt(LocalDateTime.now());
        book.setUser(user);
        if (coverUrl != null && !coverUrl.isBlank()) {
            String trimmed = coverUrl.trim();
            if (!trimmed.startsWith("data:") && trimmed.length() <= 500) {
                book.setCoverUrl(trimmed);
            }
        }
        if (publishTime != null && !publishTime.isBlank()) {
            book.setPublishTime(LocalDate.parse(publishTime, DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        }
        bookRepository.save(book);

        userBookRepository.findByUserAndBook(user, book).orElseGet(() -> {
            UserBookEntity ub = new UserBookEntity();
            ub.setUser(user);
            ub.setBook(book);
            return userBookRepository.save(ub);
        });

        String pipelineStatus = "success";
        String pipelineMessage = "book pipeline built";
        BookPipelineBuildResult pipelineResult = null;
        try {
            pipelineResult = bookStructureService.rebuildBookStructure(uid, book.getId());
        } catch (Exception ex) {
            pipelineStatus = "failed";
            pipelineMessage = ex.getMessage() == null ? "book pipeline failed" : ex.getMessage();
        }

        Map<String, Object> data = new HashMap<>();
        data.put("book_id", book.getId());
        data.put("book_name", book.getBookName());
        data.put("pipeline_status", pipelineStatus);
        data.put("pipeline_message", pipelineMessage);
        data.put("retrieval_index_status", book.getRetrievalIndexStatus());
        data.put("retrieval_index_message", book.getRetrievalIndexMessage());
        data.put("dedup_mode", isNewBook ? "inserted" : "updated");
        if (pipelineResult != null) {
            data.put("chapter_count", pipelineResult.getChapterCount());
            data.put("chunk_count", pipelineResult.getChunkCount());
            data.put("vector_count", pipelineResult.getVectorCount());
            data.put("retrieval_chunk_count", pipelineResult.getRetrievalChunkCount());
            data.put("retrieval_vector_count", pipelineResult.getRetrievalVectorCount());
            data.put("pipeline_elapsed_ms", pipelineResult.getElapsedMs());
        }
        return ApiResponse.ok(isNewBook ? "import success" : "import updated", data);
    }

    @GetMapping("/bookshelf/")
    @Transactional(readOnly = true)
    public ApiResponse<List<Map<String, Object>>> bookshelf(HttpSession session) {
        try {
            Long uid = SessionUtil.getUserId(session);
            if (uid == null) {
                return ApiResponse.error(401, "user not logged in");
            }
            UserEntity user = userRepository.findById(uid).orElse(null);
            if (user == null) {
                return ApiResponse.error(404, "user not found");
            }
            
            List<UserBookEntity> userBooks = userBookRepository.findByUser(user);
            if (userBooks == null) {
                userBooks = new ArrayList<>();
            }
            
            List<Map<String, Object>> list = new ArrayList<>();
            for (UserBookEntity ub : userBooks) {
                if (ub == null) continue;
                BookEntity b = ub.getBook();
                if (b == null) continue;
                
                Map<String, Object> m = new HashMap<>();
                m.put("id", b.getId());
                m.put("book_name", b.getBookName() != null ? b.getBookName() : "Untitled");
                m.put("author", b.getAuthor() != null ? b.getAuthor() : "Unknown");
                m.put("category", b.getCategory() != null ? b.getCategory() : "鍏朵粬");
                m.put("publish_time", b.getPublishTime() == null ? null : b.getPublishTime().toString());
                m.put("cover_url", b.getCoverUrl());
                m.put("retrieval_index_status", b.getRetrievalIndexStatus());
                m.put("retrieval_index_message", b.getRetrievalIndexMessage());
                m.put("add_time", ub.getAddTime() == null ? null : ub.getAddTime().toString());
                
                // include collect / pinned states if exists
                UserReadingRecordEntity rec = recordRepository.findByUserAndBook(user, b).orElse(null);
                m.put("is_collect", rec == null ? false : rec.isCollect());
                m.put("is_pinned", rec == null ? false : rec.isPinned());
                list.add(m);
            }
            return ApiResponse.ok(list);
        } catch (Exception e) {
            e.printStackTrace();
            return ApiResponse.error(500, "鑾峰彇涔︽灦鍒楄〃澶辫触: " + e.getMessage());
        }
    }

    @GetMapping("/detail/{bookId}/")
    @Transactional
    public ApiResponse<Map<String, Object>> bookDetail(@PathVariable("bookId") Long bookId, HttpSession session) {
        Optional<BookEntity> opt = bookRepository.findById(bookId);
        if (opt.isEmpty()) {
            return ApiResponse.error(404, "book not found");
        }
        BookEntity book = opt.get();
        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        userBookRepository.findByUserAndBook(user, book).orElseGet(() -> {
            UserBookEntity ub = new UserBookEntity();
            ub.setUser(user);
            ub.setBook(book);
            return userBookRepository.save(ub);
        });

        UserReadingRecordEntity record = recordRepository.findByUserAndBook(user, book)
                .orElseGet(() -> {
                    UserReadingRecordEntity r = new UserReadingRecordEntity();
                    r.setUser(user);
                    r.setBook(book);
                    return r;
                });
        record.setReadCount(record.getReadCount() + 1);
        recordRepository.save(record);

        boolean isCollect = record.isCollect();
        boolean isPinned = record.isPinned();

        Map<String, Object> data = new HashMap<>();
        data.put("id", book.getId());
        data.put("book_name", book.getBookName());
        data.put("author", book.getAuthor());
        data.put("category", book.getCategory());
        data.put("publish_time", book.getPublishTime());
        data.put("cover_url", book.getCoverUrl());
        data.put("content", book.getContent());
        data.put("retrieval_index_status", book.getRetrievalIndexStatus());
        data.put("retrieval_index_message", book.getRetrievalIndexMessage());
        data.put("retrieval_index_updated_at", book.getRetrievalIndexUpdatedAt() == null ? null : book.getRetrievalIndexUpdatedAt().toString());
        data.put("is_collect", isCollect);
        data.put("is_pinned", isPinned);
        List<Map<String, Object>> chapters = new ArrayList<>();
        for (ChapterEntity chapter : chapterRepository.findByBookOrderByChapterNoAsc(book)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", chapter.getId());
            item.put("chapter_no", chapter.getChapterNo());
            item.put("chapter_title", chapter.getChapterTitle());
            item.put("chapter_content", chapter.getChapterContent());
            item.put("char_start", chapter.getCharStart());
            item.put("char_end", chapter.getCharEnd());
            chapters.add(item);
        }
        data.put("chapters", chapters);
        return ApiResponse.ok(data);
    }

    @GetMapping("/index-status/{bookId}/")
    @Transactional(readOnly = true)
    public ApiResponse<Map<String, Object>> indexStatus(@PathVariable("bookId") Long bookId, HttpSession session) {
        Long uid = SessionUtil.getUserId(session);
        if (uid == null) {
            return ApiResponse.error(401, "user not logged in");
        }
        UserEntity user = userRepository.findById(uid).orElseThrow();
        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null || book.getUser() == null || !Objects.equals(book.getUser().getId(), user.getId())) {
            return ApiResponse.error(404, "book not found");
        }
        long chunkCount = chunkRepository.countByChapter_Book(book);
        long retrievalChunkCount = retrievalChunkRepository.countByBook_Id(bookId);
        long retrievalVectorCount = retrievalChunkVectorRepository.countByBookId(bookId);
        String status = book.getRetrievalIndexStatus() == null ? "" : book.getRetrievalIndexStatus().trim().toUpperCase();
        int progress;
        if ("READY".equals(status)) {
            progress = 100;
        } else if ("FAILED".equals(status)) {
            progress = 0;
        } else if (retrievalChunkCount > 0) {
            progress = (int) Math.round(Math.min(99.0, (retrievalVectorCount * 100.0) / retrievalChunkCount));
        } else if (chunkCount > 0 && "RUNNING".equals(status)) {
            progress = 5;
        } else {
            progress = 0;
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("book_id", book.getId());
        data.put("retrieval_index_status", book.getRetrievalIndexStatus());
        data.put("retrieval_index_message", book.getRetrievalIndexMessage());
        data.put("retrieval_index_updated_at", book.getRetrievalIndexUpdatedAt() == null ? null : book.getRetrievalIndexUpdatedAt().toString());
        data.put("retrieval_chunk_count", retrievalChunkCount);
        data.put("retrieval_vector_count", retrievalVectorCount);
        data.put("retrieval_progress", progress);
        data.put("retrieval_ready", "READY".equals(status));
        return ApiResponse.ok(data);
    }

    @PostMapping("/collect/")
    @Transactional
    public ApiResponse<Map<String, Object>> collect(@RequestBody Map<String, Object> body, HttpSession session) {
        Object bookIdObj = body.get("book_id");
        Object isCollectObj = body.get("is_collect");
        if (bookIdObj == null) return ApiResponse.error(400, "book not found");
        Long bookId = Long.valueOf(String.valueOf(bookIdObj));
        boolean isCollect = "true".equalsIgnoreCase(String.valueOf(isCollectObj));

        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null) return ApiResponse.error(404, "book not found");

        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        UserReadingRecordEntity record = recordRepository.findByUserAndBook(user, book)
                .orElseGet(() -> {
                    UserReadingRecordEntity r = new UserReadingRecordEntity();
                    r.setUser(user);
                    r.setBook(book);
                    return r;
                });
        record.setCollect(isCollect);
        recordRepository.save(record);
        return ApiResponse.ok(isCollect ? "book collected" : "book uncollected", null);
    }

    @GetMapping("/collect/list/")
    @Transactional(readOnly = true)
    public ApiResponse<List<Map<String, Object>>> collectList(HttpSession session) {
        try {
            Long uid = SessionUtil.getUserId(session);
            if (uid == null) {
                return ApiResponse.error(401, "user not logged in");
            }
            UserEntity user = userRepository.findById(uid).orElse(null);
            if (user == null) {
                return ApiResponse.error(404, "user not found");
            }
            
            List<UserReadingRecordEntity> records = recordRepository.findByUserAndIsCollectTrue(user);
            if (records == null) {
                records = new ArrayList<>();
            }
            
            List<Map<String, Object>> data = new ArrayList<>();
            for (UserReadingRecordEntity r : records) {
                if (r == null) continue;
                BookEntity b = r.getBook();
                if (b == null) continue;
                
                Map<String, Object> m = new HashMap<>();
                m.put("id", b.getId());
                m.put("book_name", b.getBookName() != null ? b.getBookName() : "Untitled");
                m.put("author", b.getAuthor() != null ? b.getAuthor() : "Unknown");
                m.put("category", b.getCategory() != null ? b.getCategory() : "鍏朵粬");
                m.put("cover_url", b.getCoverUrl());
                m.put("is_collect", true);
                m.put("is_pinned", r.isPinned());
                data.add(m);
            }
            return ApiResponse.ok(data);
        } catch (Exception e) {
            e.printStackTrace();
            return ApiResponse.error(500, "鑾峰彇鏀惰棌鍒楄〃澶辫触: " + e.getMessage());
        }
    }

    @PostMapping("/pin/")
    @Transactional
    public ApiResponse<Map<String, Object>> pin(@RequestBody Map<String, Object> body, HttpSession session) {
        Object bookIdObj = body.get("book_id");
        Object isPinnedObj = body.get("is_pinned");
        if (bookIdObj == null) return ApiResponse.error(400, "book_id 涓嶈兘涓虹┖");
        Long bookId = Long.valueOf(String.valueOf(bookIdObj));
        boolean isPinned = "true".equalsIgnoreCase(String.valueOf(isPinnedObj));

        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null) return ApiResponse.error(404, "book not found");

        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();
        UserReadingRecordEntity record = recordRepository.findByUserAndBook(user, book)
                .orElseGet(() -> {
                    UserReadingRecordEntity r = new UserReadingRecordEntity();
                    r.setUser(user);
                    r.setBook(book);
                    return r;
                });
        record.setPinned(isPinned);
        recordRepository.save(record);
        return ApiResponse.ok(isPinned ? "book pinned" : "book unpinned", null);
    }

    @PostMapping("/trash/")
    @Transactional
    public ApiResponse<Map<String, Object>> trash(@RequestBody Map<String, Object> body, HttpSession session) {
        Object bookIdObj = body.get("book_id");
        if (bookIdObj == null) return ApiResponse.error(400, "book not found");
        Long bookId = Long.valueOf(String.valueOf(bookIdObj));

        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();
        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null) return ApiResponse.error(404, "book not found");

        moveToTrash(user, book);
        return ApiResponse.ok("宸茬Щ鍏ュ洖鏀剁珯", null);
    }

    @PostMapping("/trash/batch/")
    @Transactional
    public ApiResponse<Map<String, Object>> trashBatch(@RequestBody Map<String, Object> body, HttpSession session) {
        Object idsObj = body.get("book_ids");
        if (!(idsObj instanceof List<?> ids)) {
            return ApiResponse.error(400, "book_ids 涓嶈兘涓虹┖");
        }
        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        int moved = 0;
        for (Object idObj : ids) {
            Long bid = Long.valueOf(String.valueOf(idObj));
            BookEntity book = bookRepository.findById(bid).orElse(null);
            if (book == null) continue;
            moveToTrash(user, book);
            moved++;
        }
        Map<String, Object> data = new HashMap<>();
        data.put("moved", moved);
        return ApiResponse.ok("宸叉壒閲忕Щ鍏ュ洖鏀剁珯", data);
    }

    @GetMapping("/trash/list/")
    @Transactional
    public ApiResponse<List<Map<String, Object>>> trashList(HttpSession session) {
        try {
            Long uid = SessionUtil.getUserId(session);
            if (uid == null) {
                return ApiResponse.error(401, "user not logged in");
            }
            UserEntity user = userRepository.findById(uid).orElse(null);
            if (user == null) {
                return ApiResponse.error(404, "user not found");
            }
            
            cleanupTrash(user);

            List<UserTrashEntity> list = trashRepository.findByUserOrderByDeletedAtDesc(user);
            if (list == null) {
                list = new ArrayList<>();
            }
            
            List<Map<String, Object>> data = new ArrayList<>();
            for (UserTrashEntity t : list) {
                if (t == null) continue;
                BookEntity b = t.getBook();
                if (b == null) continue;
                
                Map<String, Object> m = new HashMap<>();
                m.put("book_id", b.getId());
                m.put("book_name", b.getBookName() != null ? b.getBookName() : "Untitled");
                m.put("author", b.getAuthor() != null ? b.getAuthor() : "Unknown");
                m.put("category", b.getCategory() != null ? b.getCategory() : "鍏朵粬");
                m.put("cover_url", b.getCoverUrl());
                m.put("deleted_at", t.getDeletedAt() == null ? null : t.getDeletedAt().toString());
                m.put("expire_at", t.getExpireAt() == null ? null : t.getExpireAt().toString());
                data.add(m);
            }
            return ApiResponse.ok(data);
        } catch (Exception e) {
            e.printStackTrace();
            return ApiResponse.error(500, "鑾峰彇鍥炴敹绔欏垪琛ㄥけ璐? " + e.getMessage());
        }
    }

    @PostMapping("/trash/restore/")
    @Transactional
    public ApiResponse<Map<String, Object>> restoreTrash(@RequestBody Map<String, Object> body, HttpSession session) {
        Object bookIdObj = body.get("book_id");
        if (bookIdObj == null) return ApiResponse.error(400, "book_id 涓嶈兘涓虹┖");
        Long bookId = Long.valueOf(String.valueOf(bookIdObj));

        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();
        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null) return ApiResponse.error(404, "book not found");

        UserTrashEntity trash = trashRepository.findByUserAndBook(user, book).orElse(null);
        if (trash == null) return ApiResponse.error(404, "book not found in trash");

        userBookRepository.findByUserAndBook(user, book).orElseGet(() -> {
            UserBookEntity ub = new UserBookEntity();
            ub.setUser(user);
            ub.setBook(book);
            return userBookRepository.save(ub);
        });
        trashRepository.delete(trash);
        return ApiResponse.ok("宸叉仮澶嶅埌涔︽灦", null);
    }

    @PostMapping("/trash/restore/batch/")
    @Transactional
    public ApiResponse<Map<String, Object>> restoreTrashBatch(@RequestBody Map<String, Object> body, HttpSession session) {
        Object idsObj = body.get("book_ids");
        if (!(idsObj instanceof List<?> ids)) {
            return ApiResponse.error(400, "book_ids 涓嶈兘涓虹┖");
        }
        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        int restored = 0;
        for (Object idObj : ids) {
            Long bid = Long.valueOf(String.valueOf(idObj));
            BookEntity book = bookRepository.findById(bid).orElse(null);
            if (book == null) continue;
            UserTrashEntity trash = trashRepository.findByUserAndBook(user, book).orElse(null);
            if (trash == null) continue;
            userBookRepository.findByUserAndBook(user, book).orElseGet(() -> {
                UserBookEntity ub = new UserBookEntity();
                ub.setUser(user);
                ub.setBook(book);
                return userBookRepository.save(ub);
            });
            trashRepository.delete(trash);
            restored++;
        }
        Map<String, Object> data = new HashMap<>();
        data.put("restored", restored);
        return ApiResponse.ok("batch restore completed", data);
    }

    @PostMapping("/delete/")
    @Transactional
    public ApiResponse<Map<String, Object>> deletePermanently(@RequestBody Map<String, Object> body, HttpSession session) {
        Object bookIdObj = body.get("book_id");
        if (bookIdObj == null) return ApiResponse.error(400, "book_id 涓嶈兘涓虹┖");
        Long bookId = Long.valueOf(String.valueOf(bookIdObj));

        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();
        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null) return ApiResponse.error(404, "book not found");

        deleteBookForUser(user, book);
        return ApiResponse.ok("book permanently deleted", null);
    }

    @PostMapping("/delete/batch/")
    @Transactional
    public ApiResponse<Map<String, Object>> deletePermanentlyBatch(@RequestBody Map<String, Object> body, HttpSession session) {
        Object idsObj = body.get("book_ids");
        if (!(idsObj instanceof List<?> ids)) {
            return ApiResponse.error(400, "book_ids 涓嶈兘涓虹┖");
        }
        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        int deleted = 0;
        for (Object idObj : ids) {
            Long bid = Long.valueOf(String.valueOf(idObj));
            BookEntity book = bookRepository.findById(bid).orElse(null);
            if (book == null) continue;
            deleteBookForUser(user, book);
            deleted++;
        }
        Map<String, Object> data = new HashMap<>();
        data.put("deleted", deleted);
        return ApiResponse.ok("batch permanent delete completed", data);
    }

    @PostMapping("/summary/")
    public ApiResponse<Map<String, Object>> summary(@RequestBody Map<String, Object> body) {
        Object bookIdObj = body.get("book_id");
        if (bookIdObj == null) return ApiResponse.error(404, "book not found");
        Long bookId = Long.valueOf(String.valueOf(bookIdObj));
        BookEntity book = bookRepository.findById(bookId).orElse(null);
        if (book == null) return ApiResponse.error(404, "book not found");

        String content = book.getContent() == null ? "" : book.getContent();
        String summary = content.length() > 200 ? content.substring(0, 200) + "..." : content;
        Map<String, Object> data = new HashMap<>();
        data.put("summary", summary);
        return ApiResponse.ok(data);
    }

    @GetMapping("/recommend/")
    public ApiResponse<List<Map<String, Object>>> recommend(HttpSession session) {
        Long uid = SessionUtil.getUserId(session);
        UserEntity user = userRepository.findById(uid).orElseThrow();

        LocalDateTime since = LocalDateTime.now().minusDays(30);
        List<UserReadingRecordEntity> active = recordRepository
                .findByUserAndLastReadTimeAfterAndReadCountGreaterThanEqual(user, since, 2);

        Map<String, Integer> categoryScores = new HashMap<>();
        for (UserReadingRecordEntity r : active) {
            String cat = r.getBook().getCategory() == null ? "鍏朵粬" : r.getBook().getCategory();
            int score = r.getReadCount() + (r.isCollect() ? 3 : 0);
            categoryScores.put(cat, categoryScores.getOrDefault(cat, 0) + score);
        }

        Set<Long> ownedIds = new HashSet<>();
        for (UserBookEntity ub : userBookRepository.findByUser(user)) {
            ownedIds.add(ub.getBook().getId());
        }
        Set<Long> excludeIds = ownedIds.isEmpty() ? Collections.singleton(-1L) : ownedIds;

        List<BookEntity> recommendBooks = new ArrayList<>();
        if (!categoryScores.isEmpty()) {
            List<String> topCategories = categoryScores.entrySet().stream()
                    .sorted((a, b) -> b.getValue() - a.getValue())
                    .limit(2)
                    .map(Map.Entry::getKey)
                    .toList();
            recommendBooks.addAll(
                    bookRepository.findByCategoryInAndIdNotInOrderByCreateTimeDesc(
                            topCategories, excludeIds, PageRequest.of(0, 10)
                    )
            );
        }

        if (recommendBooks.size() < 5) {
            Set<Long> exclude = new HashSet<>(excludeIds);
            for (BookEntity b : recommendBooks) exclude.add(b.getId());
            recommendBooks.addAll(
                    bookRepository.findHotBooks(exclude, PageRequest.of(0, 5 - recommendBooks.size()))
            );
        }

        List<Map<String, Object>> data = new ArrayList<>();
        for (BookEntity b : recommendBooks) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", b.getId());
            m.put("book_name", b.getBookName());
            m.put("author", b.getAuthor());
            m.put("category", b.getCategory());
            m.put("publish_time", b.getPublishTime());
            m.put("cover_url", b.getCoverUrl());
            data.add(m);
        }
        return ApiResponse.ok(data);
    }

    private String sha256Hex(String text) {
        String safe = text == null ? "" : text;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] encoded = digest.digest(safe.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(encoded.length * 2);
            for (byte b : encoded) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private String decodeText(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return "";
        if (bytes.length >= 3 && (bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF)) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        if (bytes.length >= 2 && (bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE)) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }
        if (bytes.length >= 2 && (bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF)) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }

        if (isValidUtf8(bytes)) {
            String utf8 = new String(bytes, StandardCharsets.UTF_8);
            if (garbageRate(utf8) <= 0.01) return utf8;
        }

        String gb18030 = new String(bytes, Charset.forName("GB18030"));
        double gb18030Garbage = garbageRate(gb18030);

        String gbk = new String(bytes, Charset.forName("GBK"));
        double gbkGarbage = garbageRate(gbk);
        if (gbkGarbage < gb18030Garbage) return gbk;

        return gb18030;
    }

    private double garbageRate(String text) {
        if (text == null || text.isEmpty()) return 0;
        long total = text.length();
        long bad = text.chars().filter(c -> c == 0xFFFD).count();
        return (double) bad / Math.max(1, total);
    }

    private boolean isValidUtf8(byte[] bytes) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder();
        decoder.onMalformedInput(CodingErrorAction.REPORT);
        decoder.onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes));
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    private void moveToTrash(UserEntity user, BookEntity book) {
        userBookRepository.findByUserAndBook(user, book).ifPresent(userBookRepository::delete);
        recordRepository.findByUserAndBook(user, book).ifPresent(recordRepository::delete);

        UserTrashEntity trash = trashRepository.findByUserAndBook(user, book).orElseGet(() -> {
            UserTrashEntity t = new UserTrashEntity();
            t.setUser(user);
            t.setBook(book);
            return t;
        });
        LocalDateTime now = LocalDateTime.now();
        trash.setDeletedAt(now);
        trash.setExpireAt(now.plusDays(7));
        trashRepository.save(trash);

        cleanupTrash(user);
    }

    private void deleteBookForUser(UserEntity user, BookEntity book) {
        userBookRepository.findByUserAndBook(user, book).ifPresent(userBookRepository::delete);
        recordRepository.findByUserAndBook(user, book).ifPresent(recordRepository::delete);
        trashRepository.findByUserAndBook(user, book).ifPresent(trashRepository::delete);
        tryDeleteOrphan(book);
    }

    private void cleanupTrash(UserEntity user) {
        LocalDateTime now = LocalDateTime.now();
        List<UserTrashEntity> expired = trashRepository.findByUserAndExpireAtBefore(user, now);
        for (UserTrashEntity t : expired) {
            trashRepository.delete(t);
            tryDeleteOrphan(t.getBook());
        }

        long count = trashRepository.countByUser(user);
        if (count > 30) {
            int over = (int) (count - 30);
            List<UserTrashEntity> oldest = trashRepository.findByUserOrderByDeletedAtAsc(user, PageRequest.of(0, over));
            for (UserTrashEntity t : oldest) {
                trashRepository.delete(t);
                tryDeleteOrphan(t.getBook());
            }
        }
    }

    private void tryDeleteOrphan(BookEntity book) {
        long inShelf = userBookRepository.countByBook(book);
        long inTrash = trashRepository.countByBook(book);
        if (inShelf == 0 && inTrash == 0) {
            if (book.getRetrievalIndexStatus() == null || book.getRetrievalIndexStatus().isBlank()) {
                book.setRetrievalIndexStatus("PENDING");
            }
            // 先删书籍结构，避免 books <- chapters 外键约束报错
            clearBookStructure(book);
            // 清理摘要记录（若有）
            summaryRepository.deleteAll(summaryRepository.findByBookId(Math.toIntExact(book.getId())));
            bookRepository.delete(book);
        }
    }

    private void clearBookStructure(BookEntity book) {
        retrievalChunkVectorRepository.deleteByRetrievalChunk_Book(book);
        retrievalChunkRepository.deleteByBook(book);
        chunkVectorRepository.deleteByChunk_Chapter_Book(book);
        chunkRepository.deleteByChapter_Book(book);
        chapterRepository.deleteByBook(book);
    }
}
