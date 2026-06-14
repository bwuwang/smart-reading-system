-- Ensure pgvector and book pipeline schema are aligned with chapter/chunk/vector workflow.
-- Execute against reading_db (PostgreSQL) once after deployment.

CREATE EXTENSION IF NOT EXISTS vector;

ALTER TABLE books
    ADD COLUMN IF NOT EXISTS content_hash VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_books_user_content_hash
    ON books (user_id, content_hash)
    WHERE content_hash IS NOT NULL;

CREATE TABLE IF NOT EXISTS chapters (
    chapter_id BIGSERIAL PRIMARY KEY,
    book_id BIGINT NOT NULL REFERENCES books(id) ON DELETE CASCADE,
    chapter_no INTEGER NOT NULL,
    chapter_title VARCHAR(255) NOT NULL,
    chapter_content TEXT NOT NULL,
    char_start INTEGER NOT NULL,
    char_end INTEGER NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_chapters_book_chapter_no
    ON chapters (book_id, chapter_no);

CREATE TABLE IF NOT EXISTS chunks (
    chunk_id BIGSERIAL PRIMARY KEY,
    chapter_id BIGINT NOT NULL REFERENCES chapters(chapter_id) ON DELETE CASCADE,
    chunk_no INTEGER NOT NULL,
    chunk_content TEXT NOT NULL,
    token_count INTEGER NOT NULL,
    char_start INTEGER NOT NULL,
    char_end INTEGER NOT NULL,
    chunk_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_chunks_chapter_chunk_no
    ON chunks (chapter_id, chunk_no);

CREATE INDEX IF NOT EXISTS idx_chunks_chapter_id ON chunks(chapter_id);
CREATE INDEX IF NOT EXISTS idx_chunks_hash ON chunks(chunk_hash);

CREATE TABLE IF NOT EXISTS chunk_vectors (
    vector_id BIGSERIAL PRIMARY KEY,
    chunk_id BIGINT NOT NULL UNIQUE REFERENCES chunks(chunk_id) ON DELETE CASCADE,
    embedding_model VARCHAR(100) NOT NULL DEFAULT 'bge-m3',
    vector_dim INTEGER NOT NULL DEFAULT 1024,
    embedding vector(1024) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE chunk_vectors
    ADD COLUMN IF NOT EXISTS embedding_model VARCHAR(100) NOT NULL DEFAULT 'bge-m3';

ALTER TABLE chunk_vectors
    ADD COLUMN IF NOT EXISTS vector_dim INTEGER NOT NULL DEFAULT 1024;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'chunk_vectors'
          AND column_name = 'embedding'
          AND udt_name <> 'vector'
    ) THEN
        ALTER TABLE chunk_vectors
            ALTER COLUMN embedding TYPE vector(1024)
            USING embedding::vector;
    END IF;
END
$$;

CREATE INDEX IF NOT EXISTS idx_chunk_vectors_embedding_ivfflat
    ON chunk_vectors USING ivfflat (embedding vector_cosine_ops)
    WITH (lists = 100);

CREATE INDEX IF NOT EXISTS idx_chunk_vectors_chunk_id ON chunk_vectors(chunk_id);
