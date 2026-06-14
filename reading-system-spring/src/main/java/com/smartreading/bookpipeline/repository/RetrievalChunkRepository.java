package com.smartreading.bookpipeline.repository;

import com.smartreading.bookpipeline.entity.RetrievalChunkEntity;
import com.smartreading.entity.BookEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RetrievalChunkRepository extends JpaRepository<RetrievalChunkEntity, Long> {
    long countByBook(BookEntity book);

    long countByBook_Id(Long bookId);

    void deleteByBook(BookEntity book);

    @Query(
            value = """
            SELECT
                rc.id AS retrieval_chunk_id,
                rc.parent_chunk_id,
                ch.chapter_no,
                c.chunk_no,
                rc.subchunk_no,
                rc.char_start,
                rc.char_end,
                rc.content
            FROM retrieval_chunks rc
            JOIN chunks c ON c.chunk_id = rc.parent_chunk_id
            JOIN chapters ch ON ch.chapter_id = rc.chapter_id
            WHERE rc.book_id = :bookId
              AND rc.parent_chunk_id IN (:parentChunkIds)
            ORDER BY rc.parent_chunk_id ASC, rc.subchunk_no ASC
            """,
            nativeQuery = true
    )
    List<Object[]> findQaRowsByBookIdAndParentChunkIds(@Param("bookId") Long bookId,
                                                        @Param("parentChunkIds") List<Long> parentChunkIds);
}
