package com.smartreading.bookpipeline.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "chunks",
        uniqueConstraints = {
                @UniqueConstraint(columnNames = {"chapter_id", "chunk_no"})
        }
)
public class ChunkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "chunk_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "chapter_id", nullable = false)
    private ChapterEntity chapter;

    @Column(name = "chunk_no", nullable = false)
    private Integer chunkNo;

    @Lob
    @Column(name = "chunk_content", nullable = false)
    private String chunkContent;

    @Column(name = "token_count", nullable = false)
    private Integer tokenCount;

    @Column(name = "char_start", nullable = false)
    private Integer charStart;

    @Column(name = "char_end", nullable = false)
    private Integer charEnd;

    @Column(name = "chunk_hash", nullable = false, length = 64)
    private String chunkHash;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public ChapterEntity getChapter() {
        return chapter;
    }

    public Integer getChunkNo() {
        return chunkNo;
    }

    public String getChunkContent() {
        return chunkContent;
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

    public String getChunkHash() {
        return chunkHash;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setChapter(ChapterEntity chapter) {
        this.chapter = chapter;
    }

    public void setChunkNo(Integer chunkNo) {
        this.chunkNo = chunkNo;
    }

    public void setChunkContent(String chunkContent) {
        this.chunkContent = chunkContent;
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

    public void setChunkHash(String chunkHash) {
        this.chunkHash = chunkHash;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}

