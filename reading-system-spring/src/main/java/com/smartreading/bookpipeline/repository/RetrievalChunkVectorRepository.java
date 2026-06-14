package com.smartreading.bookpipeline.repository;

import com.smartreading.bookpipeline.entity.RetrievalChunkVectorEntity;
import com.smartreading.entity.BookEntity;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface RetrievalChunkVectorRepository extends JpaRepository<RetrievalChunkVectorEntity, Long> {
    long countByRetrievalChunk_Book(BookEntity book);

    @Query(
            value = """
            SELECT COUNT(*)
            FROM retrieval_chunk_vectors rv
            JOIN retrieval_chunks rc ON rc.id = rv.retrieval_chunk_id
            WHERE rc.book_id = :bookId
            """,
            nativeQuery = true
    )
    long countByBookId(@Param("bookId") Long bookId);

    void deleteByRetrievalChunk_Book(BookEntity book);

    @Modifying
    @Transactional
    @Query(
            value = """
            INSERT INTO retrieval_chunk_vectors (retrieval_chunk_id, embedding_model, vector_dim, embedding)
            VALUES (:retrievalChunkId, :embeddingModel, :vectorDim, CAST(:embedding AS vector))
            ON CONFLICT (retrieval_chunk_id) DO UPDATE SET
                embedding_model = EXCLUDED.embedding_model,
                vector_dim = EXCLUDED.vector_dim,
                embedding = EXCLUDED.embedding
            """,
            nativeQuery = true
    )
    void upsertVector(@Param("retrievalChunkId") Long retrievalChunkId,
                      @Param("embeddingModel") String embeddingModel,
                      @Param("vectorDim") Integer vectorDim,
                      @Param("embedding") String embedding);

    @Query(
            value = """
            SELECT
                rc.id AS retrieval_chunk_id,
                rc.parent_chunk_id AS parent_chunk_id,
                ch.chapter_no AS chapter_no,
                c.chunk_no AS chunk_no,
                rc.subchunk_no AS subchunk_no,
                rc.char_start AS char_start,
                rc.char_end AS char_end,
                rc.token_count AS token_count,
                ROUND((1 - (rv.embedding <=> CAST(:queryVector AS vector)))::numeric, 6) AS semantic_score,
                REPLACE(REPLACE(LEFT(rc.content, :snippetLength), CHR(10), ' '), CHR(13), ' ') AS snippet
            FROM retrieval_chunk_vectors rv
            JOIN retrieval_chunks rc ON rc.id = rv.retrieval_chunk_id
            JOIN chunks c ON c.chunk_id = rc.parent_chunk_id
            JOIN chapters ch ON ch.chapter_id = rc.chapter_id
            WHERE rc.book_id = :bookId
            ORDER BY rv.embedding <=> CAST(:queryVector AS vector)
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
            WITH matched AS (
                SELECT
                    rc.id AS retrieval_chunk_id,
                    rc.parent_chunk_id,
                    ch.chapter_no,
                    c.chunk_no,
                    rc.subchunk_no,
                    rc.char_start,
                    rc.char_end,
                    rc.token_count,
                    rc.content,
                    POSITION(LOWER(:keyword) IN LOWER(rc.content)) AS keyword_pos
                FROM retrieval_chunks rc
                JOIN chunks c ON c.chunk_id = rc.parent_chunk_id
                JOIN chapters ch ON ch.chapter_id = rc.chapter_id
                WHERE rc.book_id = :bookId
                  AND LOWER(rc.content) LIKE CONCAT('%', LOWER(:keyword), '%')
            )
            SELECT
                retrieval_chunk_id,
                parent_chunk_id,
                chapter_no,
                chunk_no,
                subchunk_no,
                char_start,
                char_end,
                token_count,
                1.0::double precision AS semantic_score,
                REPLACE(REPLACE(
                    SUBSTRING(content FROM GREATEST(keyword_pos - 60, 1) FOR :snippetLength),
                    CHR(10), ' '
                ), CHR(13), ' ') AS snippet
            FROM matched
            ORDER BY keyword_pos ASC, chapter_no ASC, chunk_no ASC, subchunk_no ASC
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
            WITH matched AS (
                SELECT
                    rc.id AS retrieval_chunk_id,
                    rc.parent_chunk_id,
                    ch.chapter_no,
                    c.chunk_no,
                    rc.subchunk_no,
                    rc.char_start,
                    rc.char_end,
                    rc.token_count,
                    rc.content,
                    POSITION(LOWER(:primaryTerm) IN LOWER(rc.content)) AS primary_pos,
                    POSITION(LOWER(:secondaryTerm) IN LOWER(rc.content)) AS secondary_pos
                FROM retrieval_chunks rc
                JOIN chunks c ON c.chunk_id = rc.parent_chunk_id
                JOIN chapters ch ON ch.chapter_id = rc.chapter_id
                WHERE rc.book_id = :bookId
                  AND LOWER(rc.content) LIKE CONCAT('%', LOWER(:primaryTerm), '%')
                  AND LOWER(rc.content) LIKE CONCAT('%', LOWER(:secondaryTerm), '%')
            )
            SELECT
                retrieval_chunk_id,
                parent_chunk_id,
                chapter_no,
                chunk_no,
                subchunk_no,
                char_start,
                char_end,
                token_count,
                1.2::double precision AS semantic_score,
                REPLACE(REPLACE(
                    SUBSTRING(content FROM GREATEST(LEAST(primary_pos, secondary_pos) - 80, 1) FOR :snippetLength),
                    CHR(10), ' '
                ), CHR(13), ' ') AS snippet
            FROM matched
            ORDER BY ABS(primary_pos - secondary_pos) ASC, chapter_no ASC, chunk_no ASC, subchunk_no ASC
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
