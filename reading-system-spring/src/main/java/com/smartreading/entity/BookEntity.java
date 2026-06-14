package com.smartreading.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "books", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "content_hash"})
})
public class BookEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 255)
    private String bookName;

    @Column(nullable = false, length = 100)
    private String author = "未知作者";

    @Column(nullable = false, length = 20)
    private String category = "其他";

    @Column(name = "publish_time")
    private LocalDate publishTime;

    @Column(length = 500, name = "cover_url")
    private String coverUrl;

    @Lob
    @Column(nullable = false, name = "content")
    private String content;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Column(name = "retrieval_index_status", length = 20)
    private String retrievalIndexStatus = "PENDING";

    @Column(name = "retrieval_index_message", length = 500)
    private String retrievalIndexMessage;

    @Column(name = "retrieval_index_updated_at")
    private LocalDateTime retrievalIndexUpdatedAt;

    @Column(name = "create_time", nullable = false)
    @CreationTimestamp
    private LocalDateTime createTime;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    public Long getId() { return id; }
    public String getBookName() { return bookName; }
    public String getAuthor() { return author; }
    public String getCategory() { return category; }
    public LocalDate getPublishTime() { return publishTime; }
    public String getCoverUrl() { return coverUrl; }
    public String getContent() { return content; }
    public String getContentHash() { return contentHash; }
    public String getRetrievalIndexStatus() { return retrievalIndexStatus == null || retrievalIndexStatus.isBlank() ? "PENDING" : retrievalIndexStatus; }
    public String getRetrievalIndexMessage() { return retrievalIndexMessage; }
    public LocalDateTime getRetrievalIndexUpdatedAt() { return retrievalIndexUpdatedAt; }
    public LocalDateTime getCreateTime() { return createTime; }
    public UserEntity getUser() { return user; }

    public void setId(Long id) { this.id = id; }
    public void setBookName(String bookName) { this.bookName = bookName; }
    public void setAuthor(String author) { this.author = author; }
    public void setCategory(String category) { this.category = category; }
    public void setPublishTime(LocalDate publishTime) { this.publishTime = publishTime; }
    public void setCoverUrl(String coverUrl) { this.coverUrl = coverUrl; }
    public void setContent(String content) { this.content = content; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public void setRetrievalIndexStatus(String retrievalIndexStatus) {
        this.retrievalIndexStatus = (retrievalIndexStatus == null || retrievalIndexStatus.isBlank())
                ? "PENDING"
                : retrievalIndexStatus;
    }
    public void setRetrievalIndexMessage(String retrievalIndexMessage) { this.retrievalIndexMessage = retrievalIndexMessage; }
    public void setRetrievalIndexUpdatedAt(LocalDateTime retrievalIndexUpdatedAt) { this.retrievalIndexUpdatedAt = retrievalIndexUpdatedAt; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
    public void setUser(UserEntity user) { this.user = user; }

    @PrePersist
    @PreUpdate
    private void ensureDefaults() {
        if (retrievalIndexStatus == null || retrievalIndexStatus.isBlank()) {
            retrievalIndexStatus = "PENDING";
        }
    }
}
