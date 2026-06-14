package com.smartreading.repository;

import com.smartreading.entity.BookEntity;
import com.smartreading.entity.UserBookEntity;
import com.smartreading.entity.UserEntity;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserBookRepository extends JpaRepository<UserBookEntity, Long> {
    @EntityGraph(attributePaths = {"book"})
    @Query("SELECT ub FROM UserBookEntity ub WHERE ub.user = :user ORDER BY ub.addTime DESC")
    List<UserBookEntity> findByUser(@Param("user") UserEntity user);
    
    Optional<UserBookEntity> findByUserAndBook(UserEntity user, BookEntity book);
    long countByBook(BookEntity book);
}
