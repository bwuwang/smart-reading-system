package com.smartreading.bookpipeline.service;

import com.smartreading.bookpipeline.dto.BookPipelineBuildResult;
import com.smartreading.bookpipeline.entity.ChapterEntity;
import com.smartreading.bookpipeline.entity.ChunkEntity;
import com.smartreading.bookpipeline.repository.ChapterRepository;
import com.smartreading.bookpipeline.repository.ChunkRepository;
import com.smartreading.bookpipeline.repository.ChunkVectorRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkVectorRepository;
import com.smartreading.bookpipeline.splitter.BookStructureSplitter;
import com.smartreading.entity.BookEntity;
import com.smartreading.repository.BookRepository;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

@Service
public class BookStructureService {

    private final BookRepository bookRepository;
    private final ChapterRepository chapterRepository;
    private final ChunkRepository chunkRepository;
    private final ChunkVectorRepository chunkVectorRepository;
    private final RetrievalChunkRepository retrievalChunkRepository;
    private final RetrievalChunkVectorRepository retrievalChunkVectorRepository;
    private final BookStructureSplitter splitter;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final RetrievalIndexBuildService retrievalIndexBuildService;

    @Value("${book.pipeline.max-chunk-tokens:1024}")
    private int maxChunkTokens;

    @Value("${book.pipeline.overlap-tokens:0}")
    private int overlapTokens;

    public BookStructureService(BookRepository bookRepository,
                                ChapterRepository chapterRepository,
                                ChunkRepository chunkRepository,
                                ChunkVectorRepository chunkVectorRepository,
                                RetrievalChunkRepository retrievalChunkRepository,
                                RetrievalChunkVectorRepository retrievalChunkVectorRepository,
                                BookStructureSplitter splitter,
                                ChunkEmbeddingService chunkEmbeddingService,
                                RetrievalIndexBuildService retrievalIndexBuildService) {
        this.bookRepository = bookRepository;
        this.chapterRepository = chapterRepository;
        this.chunkRepository = chunkRepository;
        this.chunkVectorRepository = chunkVectorRepository;
        this.retrievalChunkRepository = retrievalChunkRepository;
        this.retrievalChunkVectorRepository = retrievalChunkVectorRepository;
        this.splitter = splitter;
        this.chunkEmbeddingService = chunkEmbeddingService;
        this.retrievalIndexBuildService = retrievalIndexBuildService;
    }

    @Transactional
    public BookPipelineBuildResult rebuildBookStructure(Long userId, Long bookId) {
        long start = System.currentTimeMillis();

        BookEntity book = bookRepository.findById(bookId)
                .orElseThrow(() -> new NoSuchElementException("书籍不存在"));
        if (book.getUser() == null || !book.getUser().getId().equals(userId)) {
            throw new IllegalArgumentException("无权处理该书籍");
        }

        clearBookStructure(book);

        List<BookStructureSplitter.SplitChapter> chapters = splitter.splitChapters(book.getContent());
        Map<String, ChunkEmbeddingService.EmbeddingVector> embeddingCache = new HashMap<>();

        int chapterCount = 0;
        int chunkCount = 0;
        int vectorCount = 0;

        for (BookStructureSplitter.SplitChapter splitChapter : chapters) {
            ChapterEntity chapter = new ChapterEntity();
            chapter.setBook(book);
            chapter.setChapterNo(splitChapter.chapterNo());
            chapter.setChapterTitle(splitChapter.chapterTitle());
            chapter.setChapterContent(splitChapter.content());
            chapter.setCharStart(splitChapter.charStart());
            chapter.setCharEnd(splitChapter.charEnd());
            ChapterEntity savedChapter = chapterRepository.save(chapter);
            chapterCount++;

            List<BookStructureSplitter.SplitChunk> chunks = splitter.splitChunks(
                    splitChapter,
                    maxChunkTokens,
                    overlapTokens
            );

            for (BookStructureSplitter.SplitChunk splitChunk : chunks) {
                ChunkEntity chunk = new ChunkEntity();
                chunk.setChapter(savedChapter);
                chunk.setChunkNo(splitChunk.chunkNo());
                chunk.setChunkContent(splitChunk.content());
                chunk.setTokenCount(splitChunk.tokenCount());
                chunk.setCharStart(splitChunk.charStart());
                chunk.setCharEnd(splitChunk.charEnd());
                chunk.setChunkHash(splitChunk.chunkHash());
                ChunkEntity savedChunk = chunkRepository.save(chunk);
                chunkCount++;

                ChunkEmbeddingService.EmbeddingVector embedding =
                        embeddingCache.computeIfAbsent(splitChunk.chunkHash(), h -> chunkEmbeddingService.embed(splitChunk.content()));

                chunkVectorRepository.upsertVector(
                        savedChunk.getId(),
                        embedding.modelName(),
                        embedding.values().length,
                        serializeVector(embedding.values())
                );
                vectorCount++;
            }
        }

        book.setRetrievalIndexStatus("RUNNING");
        book.setRetrievalIndexMessage("正在划分检索chunk...");
        book.setRetrievalIndexUpdatedAt(LocalDateTime.now());
        bookRepository.save(book);

        long elapsed = System.currentTimeMillis() - start;
        BookPipelineBuildResult result = new BookPipelineBuildResult(
                bookId,
                chapterCount,
                chunkCount,
                vectorCount,
                0,
                0,
                elapsed
        );
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    retrievalIndexBuildService.buildAsync(bookId);
                }
            });
        } else {
            retrievalIndexBuildService.buildAsync(bookId);
        }
        return result;
    }

    private void clearBookStructure(BookEntity book) {
        retrievalChunkVectorRepository.deleteByRetrievalChunk_Book(book);
        retrievalChunkRepository.deleteByBook(book);
        chunkVectorRepository.deleteByChunk_Chapter_Book(book);
        chunkRepository.deleteByChapter_Book(book);
        chapterRepository.deleteByBook(book);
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
}
