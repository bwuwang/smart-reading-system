package com.smartreading.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_trash", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "book_id"})
})
public class UserTrashEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "book_id", nullable = false)
    private BookEntity book;

    @Column(name = "create_time", nullable = false)
    @CreationTimestamp
    private LocalDateTime createTime;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;
    
    @Column(name = "expire_at")
    private LocalDateTime expireAt;

    public Long getId() { return id; }
    public UserEntity getUser() { return user; }
    public BookEntity getBook() { return book; }
    public LocalDateTime getCreateTime() { return createTime; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public LocalDateTime getExpireAt() { return expireAt; }

    public void setId(Long id) { this.id = id; }
    public void setUser(UserEntity user) { this.user = user; }
    public void setBook(BookEntity book) { this.book = book; }
    public void setCreateTime(LocalDateTime createTime) { this.createTime = createTime; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
    public void setExpireAt(LocalDateTime expireAt) { this.expireAt = expireAt; }
}
