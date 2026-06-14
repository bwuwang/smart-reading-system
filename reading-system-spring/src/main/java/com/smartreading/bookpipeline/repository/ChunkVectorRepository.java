package com.smartreading.bookpipeline.repository;

import com.smartreading.bookpipeline.entity.ChunkVectorEntity;
import com.smartreading.entity.BookEntity;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ChunkVectorRepository extends JpaRepository<ChunkVectorEntity, Long> {
    long countByChunk_Chapter_Book(BookEntity book);

    void deleteByChunk_Chapter_Book(BookEntity book);

    @Modifying
    @Transactional
    @Query(
            value = """
            INSERT INTO chunk_vectors (chunk_id, embedding_model, vector_dim, embedding)
            VALUES (:chunkId, :embeddingModel, :vectorDim, CAST(:embedding AS vector))
            ON CONFLICT (chunk_id) DO UPDATE SET
                embedding_model = EXCLUDED.embedding_model,
                vector_dim = EXCLUDED.vector_dim,
                embedding = EXCLUDED.embedding
            """,
            nativeQuery = true
    )
    void upsertVector(@Param("chunkId") Long chunkId,
                      @Param("embeddingModel") String embeddingModel,
                      @Param("vectorDim") Integer vectorDim,
                      @Param("embedding") String embedding);

    @Query(
            value = """
            SELECT
                c.chunk_id AS chunk_id,
                ch.chapter_no AS chapter_no,
                c.chunk_no AS chunk_no,
                c.char_start AS char_start,
                c.char_end AS char_end,
                c.token_count AS token_count,
                ROUND((1 - (v.embedding <=> CAST(:queryVector AS vector)))::numeric, 6) AS semantic_score,
                REPLACE(REPLACE(LEFT(CONVERT_FROM(lo_get(c.chunk_content), 'UTF8'), :snippetLength), CHR(10), ' '), CHR(13), ' ') AS snippet
            FROM chunk_vectors v
            JOIN chunks c ON c.chunk_id = v.chunk_id
            JOIN chapters ch ON ch.chapter_id = c.chapter_id
            WHERE ch.book_id = :bookId
            ORDER BY v.embedding <=> CAST(:queryVector AS vector)
            LIMIT :topK
            """,
            nativeQuery = true
    )
    List<Object[]> semanticSearchByBookId(@Param("bookId") Long bookId,
                                          @Param("queryVector") String queryVector,
                                          @Param("topK") Integer topK,
                                          @Param("snippetLength") Integer snippetLength);

    @Query(
            value = """
            WITH chunk_text AS (
                SELECT
                    c.chunk_id,
                    ch.chapter_no,
                    c.chunk_no,
                    c.char_start,
                    c.char_end,
                    c.token_count,
                    CONVERT_FROM(lo_get(c.chunk_content), 'UTF8') AS content
                FROM chunks c
                JOIN chapters ch ON ch.chapter_id = c.chapter_id
                WHERE ch.book_id = :bookId
            ),
            matched AS (
                SELECT
                    *,
                    POSITION(LOWER(:keyword) IN LOWER(content)) AS keyword_pos
                FROM chunk_text
                WHERE LOWER(content) LIKE CONCAT('%', LOWER(:keyword), '%')
            )
            SELECT
                chunk_id,
                chapter_no,
                chunk_no,
                char_start,
                char_end,
                token_count,
                1.0::double precision AS semantic_score,
                REPLACE(REPLACE(
                    SUBSTRING(content FROM GREATEST(keyword_pos - 60, 1) FOR :snippetLength),
                    CHR(10), ' '
                ), CHR(13), ' ') AS snippet
            FROM matched
            ORDER BY keyword_pos ASC, chapter_no ASC, chunk_no ASC
            LIMIT :topK
            """,
            nativeQuery = true
    )
    List<Object[]> keywordSearchByBookId(@Param("bookId") Long bookId,
                                         @Param("keyword") String keyword,
                                         @Param("topK") Integer topK,
                                         @Param("snippetLength") Integer snippetLength);

    @Query(
            value = """
            WITH chunk_text AS (
                SELECT
                    c.chunk_id,
                    ch.chapter_no,
                    c.chunk_no,
                    c.char_start,
                    c.char_end,
                    c.token_count,
                    CONVERT_FROM(lo_get(c.chunk_content), 'UTF8') AS content
                FROM chunks c
                JOIN chapters ch ON ch.chapter_id = c.chapter_id
                WHERE ch.book_id = :bookId
            ),
            matched AS (
                SELECT
                    *,
                    POSITION(LOWER(:primaryTerm) IN LOWER(content)) AS primary_pos,
                    POSITION(LOWER(:secondaryTerm) IN LOWER(content)) AS secondary_pos
                FROM chunk_text
                WHERE LOWER(content) LIKE CONCAT('%', LOWER(:primaryTerm), '%')
                  AND LOWER(content) LIKE CONCAT('%', LOWER(:secondaryTerm), '%')
            )
            SELECT
                chunk_id,
                chapter_no,
                chunk_no,
                char_start,
                char_end,
                token_count,
                1.2::double precision AS semantic_score,
                REPLACE(REPLACE(
                    SUBSTRING(content FROM GREATEST(LEAST(primary_pos, secondary_pos) - 80, 1) FOR :snippetLength),
                    CHR(10), ' '
                ), CHR(13), ' ') AS snippet
            FROM matched
            ORDER BY ABS(primary_pos - secondary_pos) ASC, chapter_no ASC, chunk_no ASC
            LIMIT :topK
            """,
            nativeQuery = true
    )
    List<Object[]> keywordCoOccurrenceSearchByBookId(@Param("bookId") Long bookId,
                                                     @Param("primaryTerm") String primaryTerm,
                                                     @Param("secondaryTerm") String secondaryTerm,
                                                     @Param("topK") Integer topK,
                                                     @Param("snippetLength") Integer snippetLength);
}
