package com.smartreading.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_reading_records", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "book_id"})
})
public class UserReadingRecordEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "book_id", nullable = false)
    private BookEntity book;

    @Column(nullable = false, name = "read_count")
    private int readCount = 0;

    @Column(nullable = false, name = "is_collect")
    private boolean isCollect = false;

    @Column(nullable = false, name = "is_pinned")
    private boolean isPinned = false;

    @Column(name = "last_read_time")
    @UpdateTimestamp
    private LocalDateTime lastReadTime;

    public Long getId() { return id; }
    public UserEntity getUser() { return user; }
    public BookEntity getBook() { return book; }
    public int getReadCount() { return readCount; }
    public boolean isCollect() { return isCollect; }
    public boolean isPinned() { return isPinned; }
    public LocalDateTime getLastReadTime() { return lastReadTime; }

    public void setId(Long id) { this.id = id; }
    public void setUser(UserEntity user) { this.user = user; }
    public void setBook(BookEntity book) { this.book = book; }
    public void setReadCount(int readCount) { this.readCount = readCount; }
    public void setCollect(boolean collect) { isCollect = collect; }
    public void setPinned(boolean pinned) { isPinned = pinned; }
    public void setLastReadTime(LocalDateTime lastReadTime) { this.lastReadTime = lastReadTime; }
}
