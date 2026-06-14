package com.smartreading.bookpipeline.service;

import com.smartreading.bookpipeline.entity.ChunkEntity;
import com.smartreading.bookpipeline.entity.RetrievalChunkEntity;
import com.smartreading.bookpipeline.repository.ChunkRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkVectorRepository;
import com.smartreading.bookpipeline.splitter.BookStructureSplitter;
import com.smartreading.entity.BookEntity;
import com.smartreading.repository.BookRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@Service
public class RetrievalIndexBuildService {

    private final BookRepository bookRepository;
    private final ChunkRepository chunkRepository;
    private final RetrievalChunkRepository retrievalChunkRepository;
    private final RetrievalChunkVectorRepository retrievalChunkVectorRepository;
    private final BookStructureSplitter splitter;
    private final ChunkEmbeddingService chunkEmbeddingService;

    @Value("${book.pipeline.retrieval.max-chunk-tokens:220}")
    private int retrievalMaxChunkTokens;

    @Value("${book.pipeline.retrieval.overlap-tokens:48}")
    private int retrievalOverlapTokens;

    @Value("${book.pipeline.retrieval.min-sentences-per-chunk:2}")
    private int retrievalMinSentencesPerChunk;

    @Value("${book.pipeline.retrieval.embedding-batch-size:32}")
    private int retrievalEmbeddingBatchSize;

    public RetrievalIndexBuildService(BookRepository bookRepository,
                                      ChunkRepository chunkRepository,
                                      RetrievalChunkRepository retrievalChunkRepository,
                                      RetrievalChunkVectorRepository retrievalChunkVectorRepository,
                                      BookStructureSplitter splitter,
                                      ChunkEmbeddingService chunkEmbeddingService) {
        this.bookRepository = bookRepository;
        this.chunkRepository = chunkRepository;
        this.retrievalChunkRepository = retrievalChunkRepository;
        this.retrievalChunkVectorRepository = retrievalChunkVectorRepository;
        this.splitter = splitter;
        this.chunkEmbeddingService = chunkEmbeddingService;
    }

    @Async
    @Transactional
    public void buildAsync(Long bookId) {
        try {
            buildNow(bookId);
        } catch (Exception ex) {
            markFailed(bookId, ex);
        }
    }

    public void buildNow(Long bookId) {
        BookEntity book = bookRepository.findById(bookId)
                .orElseThrow(() -> new NoSuchElementException("书籍不存在"));
        markStatus(book, "RUNNING", "正在划分检索chunk...");

        retrievalChunkVectorRepository.deleteByRetrievalChunk_Book(book);
        retrievalChunkRepository.deleteByBook(book);

        List<ChunkEntity> parentChunks = chunkRepository.findByChapter_BookOrderByChapter_ChapterNoAscChunkNoAsc(book);
        Map<String, ChunkEmbeddingService.EmbeddingVector> embeddingCache = new HashMap<>();

        List<RetrievalChunkEntity> savedRetrievalChunks = new ArrayList<>();
        for (ChunkEntity chunk : parentChunks) {
            BookStructureSplitter.SplitChunk splitChunk = new BookStructureSplitter.SplitChunk(
                    chunk.getChunkNo(),
                    chunk.getChunkContent(),
                    chunk.getTokenCount(),
                    chunk.getCharStart(),
                    chunk.getCharEnd(),
                    chunk.getChunkHash() == null ? "" : chunk.getChunkHash()
            );
            List<BookStructureSplitter.SplitRetrievalChunk> subchunks = splitter.splitRetrievalChunks(
                    splitChunk,
                    retrievalMaxChunkTokens,
                    retrievalOverlapTokens,
                    retrievalMinSentencesPerChunk
            );
            int no = 1;
            for (BookStructureSplitter.SplitRetrievalChunk subchunk : subchunks) {
                RetrievalChunkEntity entity = new RetrievalChunkEntity();
                entity.setParentChunk(chunk);
                entity.setBook(book);
                entity.setChapter(chunk.getChapter());
                entity.setSubchunkNo(no++);
                entity.setContent(subchunk.content());
                entity.setTokenCount(subchunk.tokenCount());
                entity.setCharStart(subchunk.charStart());
                entity.setCharEnd(subchunk.charEnd());
                savedRetrievalChunks.add(retrievalChunkRepository.save(entity));
            }
        }

        List<RetrievalChunkEntity> pending = new ArrayList<>();
        List<String> pendingTexts = new ArrayList<>();
        for (RetrievalChunkEntity retrievalChunk : savedRetrievalChunks) {
            String text = retrievalChunk.getContent() == null ? "" : retrievalChunk.getContent();
            if (text.isBlank()) {
                continue;
            }
            String cacheKey = contentHash(text);
            ChunkEmbeddingService.EmbeddingVector cached = embeddingCache.get(cacheKey);
            if (cached != null) {
                upsertRetrievalVector(retrievalChunk.getId(), cached);
                continue;
            }
            pending.add(retrievalChunk);
            pendingTexts.add(text);

            if (pending.size() >= Math.max(retrievalEmbeddingBatchSize, 1)) {
                flushBatch(pending, pendingTexts, embeddingCache);
                pending.clear();
                pendingTexts.clear();
            }
        }
        if (!pending.isEmpty()) {
            flushBatch(pending, pendingTexts, embeddingCache);
        }

        markStatus(
                book,
                "READY",
                "检索chunk构建完成，可进行检索或问答。"
        );
    }

    private void flushBatch(List<RetrievalChunkEntity> pending,
                            List<String> pendingTexts,
                            Map<String, ChunkEmbeddingService.EmbeddingVector> embeddingCache) {
        List<ChunkEmbeddingService.EmbeddingVector> vectors = chunkEmbeddingService.embedBatch(
                pendingTexts,
                Math.max(retrievalEmbeddingBatchSize, 1)
        );
        for (int i = 0; i < pending.size() && i < vectors.size(); i++) {
            RetrievalChunkEntity entity = pending.get(i);
            String text = pendingTexts.get(i);
            ChunkEmbeddingService.EmbeddingVector vector = vectors.get(i);
            String cacheKey = contentHash(text);
            embeddingCache.put(cacheKey, vector);
            upsertRetrievalVector(entity.getId(), vector);
        }
    }

    private void upsertRetrievalVector(Long retrievalChunkId, ChunkEmbeddingService.EmbeddingVector vector) {
        retrievalChunkVectorRepository.upsertVector(
                retrievalChunkId,
                vector.modelName(),
                vector.values().length,
                serializeVector(vector.values())
        );
    }

    private void markStatus(BookEntity book, String status, String message) {
        book.setRetrievalIndexStatus(status);
        book.setRetrievalIndexMessage(message);
        book.setRetrievalIndexUpdatedAt(LocalDateTime.now());
        bookRepository.save(book);
    }

    private void markFailed(Long bookId, Exception ex) {
        bookRepository.findById(bookId).ifPresent(book -> {
            book.setRetrievalIndexStatus("FAILED");
            book.setRetrievalIndexMessage(ex.getMessage() == null ? "检索chunk构建失败" : ex.getMessage());
            book.setRetrievalIndexUpdatedAt(LocalDateTime.now());
            bookRepository.save(book);
        });
    }

    private String serializeVector(double[] vector) {
        StringBuilder sb = new StringBuilder();
        sb.append("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(vector[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    private String contentHash(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            return String.valueOf(text == null ? "" : text.hashCode());
        }
    }
}
