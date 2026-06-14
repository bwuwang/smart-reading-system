package com.smartreading.repository;

import com.smartreading.entity.SummaryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface SummaryRepository extends JpaRepository<SummaryEntity, Integer> {

    List<SummaryEntity> findByUserIdAndSummaryScope(Integer userId, String summaryScope);

    List<SummaryEntity> findByUserId(Integer userId);

    List<SummaryEntity> findByBookId(Integer bookId);

    List<SummaryEntity> findByChapterId(Integer chapterId);

    List<SummaryEntity> findByUserIdAndBookId(Integer userId, Integer bookId);

    @Query("SELECT s FROM SummaryEntity s WHERE s.userId = :userId AND s.isUseful = true")
    List<SummaryEntity> findUsefulSummariesByUser(@Param("userId") Integer userId);

    @Query("SELECT s FROM SummaryEntity s WHERE s.userId = :userId AND s.rating >= :minRating ORDER BY s.rating DESC")
    List<SummaryEntity> findHighRatedSummariesByUser(@Param("userId") Integer userId, @Param("minRating") Integer minRating);

    @Query("SELECT s FROM SummaryEntity s WHERE s.userId = :userId AND s.createTime BETWEEN :startTime AND :endTime")
    List<SummaryEntity> findSummariesInTimeRange(
            @Param("userId") Integer userId,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime
    );

    @Query("SELECT s FROM SummaryEntity s WHERE s.userId = :userId AND (s.title LIKE %:keyword% OR s.summaryContent LIKE %:keyword%)")
    List<SummaryEntity> searchByKeyword(@Param("userId") Integer userId, @Param("keyword") String keyword);

    Integer countByUserId(Integer userId);

    Integer countByUserIdAndSummaryScope(Integer userId, String summaryScope);

    @Query("""
            SELECT s
            FROM SummaryEntity s
            WHERE s.userId = :userId
              AND s.summaryScope = :scope
              AND s.summaryMode = :mode
              AND s.profile = :profile
              AND s.sourceHash = :sourceHash
              AND s.status = 'SUCCESS'
              AND ((:bookId IS NULL AND s.bookId IS NULL) OR s.bookId = :bookId)
              AND ((:chapterId IS NULL AND s.chapterId IS NULL) OR s.chapterId = :chapterId)
            ORDER BY s.createTime DESC
            """)
    List<SummaryEntity> findCachedCandidates(
            @Param("userId") Integer userId,
            @Param("scope") String scope,
            @Param("mode") String mode,
            @Param("profile") String profile,
            @Param("bookId") Integer bookId,
            @Param("chapterId") Integer chapterId,
            @Param("sourceHash") String sourceHash
    );

    @Query("""
            SELECT s
            FROM SummaryEntity s
            WHERE s.userId = :userId
              AND s.summaryScope = 'chapter'
              AND s.bookId = :bookId
              AND s.chapterId = :chapterId
              AND s.status = 'SUCCESS'
            ORDER BY s.createTime DESC
            """)
    List<SummaryEntity> findLatestChapterSummary(
            @Param("userId") Integer userId,
            @Param("bookId") Integer bookId,
            @Param("chapterId") Integer chapterId
    );

    @Query("""
            SELECT s
            FROM SummaryEntity s
            WHERE s.userId = :userId
              AND s.summaryScope = 'book'
              AND s.bookId = :bookId
              AND s.status = 'SUCCESS'
            ORDER BY s.createTime DESC
            """)
    List<SummaryEntity> findLatestBookSummary(
            @Param("userId") Integer userId,
            @Param("bookId") Integer bookId
    );
}
