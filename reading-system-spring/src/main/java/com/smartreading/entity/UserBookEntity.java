package com.smartreading.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "user_books", uniqueConstraints = {
        @UniqueConstraint(columnNames = {"user_id", "book_id"})
})
public class UserBookEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "book_id", nullable = false)
    private BookEntity book;

    @Column(name = "add_time", nullable = false)
    @CreationTimestamp
    private LocalDateTime addTime;

    public Long getId() { return id; }
    public UserEntity getUser() { return user; }
    public BookEntity getBook() { return book; }
    public LocalDateTime getAddTime() { return addTime; }

    public void setId(Long id) { this.id = id; }
    public void setUser(UserEntity user) { this.user = user; }
    public void setBook(BookEntity book) { this.book = book; }
    public void setAddTime(LocalDateTime addTime) { this.addTime = addTime; }
}
