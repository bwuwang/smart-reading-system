package com.smartreading.bookpipeline.entity;

import com.smartreading.entity.BookEntity;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "retrieval_chunks",
        uniqueConstraints = {
                @UniqueConstraint(columnNames = {"parent_chunk_id", "subchunk_no"})
        }
)
public class RetrievalChunkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_chunk_id", nullable = false)
    private ChunkEntity parentChunk;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "book_id", nullable = false)
    private BookEntity book;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "chapter_id", nullable = false)
    private ChapterEntity chapter;

    @Column(name = "subchunk_no", nullable = false)
    private Integer subchunkNo;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "token_count", nullable = false)
    private Integer tokenCount;

    @Column(name = "char_start", nullable = false)
    private Integer charStart;

    @Column(name = "char_end", nullable = false)
    private Integer charEnd;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public ChunkEntity getParentChunk() {
        return parentChunk;
    }

    public BookEntity getBook() {
        return book;
    }

    public ChapterEntity getChapter() {
        return chapter;
    }

    public Integer getSubchunkNo() {
        return subchunkNo;
    }

    public String getContent() {
        return content;
    }

    public Integer getTokenCount() {
        return tokenCount;
    }

    public Integer getCharStart() {
        return charStart;
    }

    public Integer getCharEnd() {
        return charEnd;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setParentChunk(ChunkEntity parentChunk) {
        this.parentChunk = parentChunk;
    }

    public void setBook(BookEntity book) {
        this.book = book;
    }

    public void setChapter(ChapterEntity chapter) {
        this.chapter = chapter;
    }

    public void setSubchunkNo(Integer subchunkNo) {
        this.subchunkNo = subchunkNo;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public void setTokenCount(Integer tokenCount) {
        this.tokenCount = tokenCount;
    }

    public void setCharStart(Integer charStart) {
        this.charStart = charStart;
    }

    public void setCharEnd(Integer charEnd) {
        this.charEnd = charEnd;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}

