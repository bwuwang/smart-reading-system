package com.smartreading.bookpipeline.repository;

import com.smartreading.bookpipeline.entity.ChunkEntity;
import com.smartreading.entity.BookEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ChunkRepository extends JpaRepository<ChunkEntity, Long> {
    long countByChapter_Book(BookEntity book);

    void deleteByChapter_Book(BookEntity book);

    List<ChunkEntity> findByChapter_BookOrderByChapter_ChapterNoAscChunkNoAsc(BookEntity book);

    List<ChunkEntity> findByChapterOrderByChunkNoAsc(com.smartreading.bookpipeline.entity.ChapterEntity chapter);

    @Query("""
            select c
            from ChunkEntity c
            join fetch c.chapter ch
            where ch.book.id = :bookId and c.id in :chunkIds
            """)
    List<ChunkEntity> findByBookIdAndIdInWithChapter(@Param("bookId") Long bookId,
                                                     @Param("chunkIds") List<Long> chunkIds);

    @Query(
            value = """
            SELECT
                c.chunk_id,
                ch.chapter_no,
                c.chunk_no,
                c.char_start,
                c.char_end,
                CONVERT_FROM(lo_get(c.chunk_content), 'UTF8') AS content
            FROM chunks c
            JOIN chapters ch ON ch.chapter_id = c.chapter_id
            WHERE ch.book_id = :bookId AND c.chunk_id IN (:chunkIds)
            """,
            nativeQuery = true
    )
    List<Object[]> findQaContextRowsByBookIdAndChunkIds(@Param("bookId") Long bookId,
                                                        @Param("chunkIds") List<Long> chunkIds);
}
