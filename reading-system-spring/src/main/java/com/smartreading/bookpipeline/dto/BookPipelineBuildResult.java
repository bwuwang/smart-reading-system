package com.smartreading.bookpipeline.dto;

public class BookPipelineBuildResult {

    private final Long bookId;
    private final int chapterCount;
    private final int chunkCount;
    private final int vectorCount;
    private final int retrievalChunkCount;
    private final int retrievalVectorCount;
    private final long elapsedMs;

    public BookPipelineBuildResult(Long bookId,
                                   int chapterCount,
                                   int chunkCount,
                                   int vectorCount,
                                   int retrievalChunkCount,
                                   int retrievalVectorCount,
                                   long elapsedMs) {
        this.bookId = bookId;
        this.chapterCount = chapterCount;
        this.chunkCount = chunkCount;
        this.vectorCount = vectorCount;
        this.retrievalChunkCount = retrievalChunkCount;
        this.retrievalVectorCount = retrievalVectorCount;
        this.elapsedMs = elapsedMs;
    }

    public Long getBookId() {
        return bookId;
    }

    public int getChapterCount() {
        return chapterCount;
    }

    public int getChunkCount() {
        return chunkCount;
    }

    public int getVectorCount() {
        return vectorCount;
    }

    public int getRetrievalChunkCount() {
        return retrievalChunkCount;
    }

    public int getRetrievalVectorCount() {
        return retrievalVectorCount;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }
}
