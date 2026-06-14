package com.smartreading.repository;

import com.smartreading.entity.BookEntity;
import com.smartreading.entity.UserEntity;
import com.smartreading.entity.UserReadingRecordEntity;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UserReadingRecordRepository extends JpaRepository<UserReadingRecordEntity, Long> {
    Optional<UserReadingRecordEntity> findByUserAndBook(UserEntity user, BookEntity book);
    
    @EntityGraph(attributePaths = {"book"})
    @Query("SELECT r FROM UserReadingRecordEntity r WHERE r.user = :user AND r.isCollect = true ORDER BY r.lastReadTime DESC")
    List<UserReadingRecordEntity> findByUserAndIsCollectTrue(@Param("user") UserEntity user);
    
    @EntityGraph(attributePaths = {"book"})
    List<UserReadingRecordEntity> findByUserAndLastReadTimeAfterAndReadCountGreaterThanEqual(
            UserEntity user, LocalDateTime since, int minReadCount
    );
}
