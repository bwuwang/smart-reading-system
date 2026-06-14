CREATE TABLE IF NOT EXISTS retrieval_chunks (
    id BIGSERIAL PRIMARY KEY,
    parent_chunk_id BIGINT NOT NULL REFERENCES chunks(chunk_id) ON DELETE CASCADE,
    book_id BIGINT NOT NULL REFERENCES books(id) ON DELETE CASCADE,
    chapter_id BIGINT NOT NULL REFERENCES chapters(chapter_id) ON DELETE CASCADE,
    subchunk_no INTEGER NOT NULL,
    content TEXT NOT NULL,
    token_count INTEGER NOT NULL,
    char_start INTEGER NOT NULL,
    char_end INTEGER NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_retrieval_chunks_parent_subchunk UNIQUE (parent_chunk_id, subchunk_no)
);

CREATE INDEX IF NOT EXISTS idx_retrieval_chunks_book_chapter
    ON retrieval_chunks (book_id, chapter_id);

CREATE INDEX IF NOT EXISTS idx_retrieval_chunks_parent_subchunk
    ON retrieval_chunks (parent_chunk_id, subchunk_no);

CREATE TABLE IF NOT EXISTS retrieval_chunk_vectors (
    id BIGSERIAL PRIMARY KEY,
    retrieval_chunk_id BIGINT NOT NULL UNIQUE REFERENCES retrieval_chunks(id) ON DELETE CASCADE,
    embedding_model VARCHAR(100) NOT NULL DEFAULT 'bge-m3',
    vector_dim INTEGER NOT NULL DEFAULT 1024,
    embedding vector(1024) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_retrieval_chunk_vectors_id
    ON retrieval_chunk_vectors (retrieval_chunk_id);

CREATE INDEX IF NOT EXISTS idx_retrieval_chunk_vectors_embedding_ivfflat
    ON retrieval_chunk_vectors USING ivfflat (embedding vector_cosine_ops)
    WITH (lists = 100);

