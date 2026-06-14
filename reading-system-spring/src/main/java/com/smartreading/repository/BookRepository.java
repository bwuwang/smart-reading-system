package com.smartreading.repository;

import com.smartreading.entity.BookEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.Set;

public interface BookRepository extends JpaRepository<BookEntity, Long> {
    @Query("select b.id from BookEntity b where b.user.id = :userId and b.contentHash = :contentHash")
    Optional<Long> findIdByUserIdAndContentHash(@Param("userId") Long userId, @Param("contentHash") String contentHash);

    @Query("select min(b.id) from BookEntity b where b.user.id = :userId and b.bookName = :bookName")
    Optional<Long> findFirstIdByUserIdAndBookName(@Param("userId") Long userId, @Param("bookName") String bookName);

    List<BookEntity> findByCategoryInAndIdNotInOrderByCreateTimeDesc(List<String> categories, Set<Long> ids, Pageable pageable);

    @Query("select b from BookEntity b where b.id not in ?1 order by b.createTime desc")
    List<BookEntity> findHotBooks(Set<Long> excludeIds, Pageable pageable);

    boolean existsByIdAndUser_Id(Long id, Long userId);

    Optional<BookEntity> findByIdAndUser_Id(Long id, Long userId);
}
