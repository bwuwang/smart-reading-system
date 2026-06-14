package com.smartreading.bookpipeline.entity;

import com.smartreading.entity.BookEntity;
import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "chapters",
        uniqueConstraints = {
                @UniqueConstraint(columnNames = {"book_id", "chapter_no"})
        }
)
public class ChapterEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "chapter_id")
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "book_id", nullable = false)
    private BookEntity book;

    @Column(name = "chapter_no", nullable = false)
    private Integer chapterNo;

    @Column(name = "chapter_title", nullable = false, length = 255)
    private String chapterTitle;

    @Lob
    @Column(name = "chapter_content", nullable = false)
    private String chapterContent;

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

    public BookEntity getBook() {
        return book;
    }

    public Integer getChapterNo() {
        return chapterNo;
    }

    public String getChapterTitle() {
        return chapterTitle;
    }

    public String getChapterContent() {
        return chapterContent;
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

    public void setBook(BookEntity book) {
        this.book = book;
    }

    public void setChapterNo(Integer chapterNo) {
        this.chapterNo = chapterNo;
    }

    public void setChapterTitle(String chapterTitle) {
        this.chapterTitle = chapterTitle;
    }

    public void setChapterContent(String chapterContent) {
        this.chapterContent = chapterContent;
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

