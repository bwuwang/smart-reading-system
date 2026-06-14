package com.smartreading.repository;

import com.smartreading.entity.BookEntity;
import com.smartreading.entity.UserEntity;
import com.smartreading.entity.UserTrashEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface UserTrashRepository extends JpaRepository<UserTrashEntity, Long> {
    Optional<UserTrashEntity> findByUserAndBook(UserEntity user, BookEntity book);
    long countByUser(UserEntity user);
    long countByBook(BookEntity book);
    
    @EntityGraph(attributePaths = {"book"})
    @Query("SELECT t FROM UserTrashEntity t WHERE t.user = :user AND t.expireAt < :time")
    List<UserTrashEntity> findByUserAndExpireAtBefore(@Param("user") UserEntity user, @Param("time") LocalDateTime time);
    
    List<UserTrashEntity> findByUserOrderByDeletedAtAsc(UserEntity user, Pageable pageable);
    
    @EntityGraph(attributePaths = {"book"})
    @Query("SELECT t FROM UserTrashEntity t WHERE t.user = :user ORDER BY t.deletedAt DESC")
    List<UserTrashEntity> findByUserOrderByDeletedAtDesc(@Param("user") UserEntity user);
}
