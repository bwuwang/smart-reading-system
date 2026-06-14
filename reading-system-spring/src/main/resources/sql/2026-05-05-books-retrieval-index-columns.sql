ALTER TABLE IF EXISTS books
    ADD COLUMN IF NOT EXISTS retrieval_index_status VARCHAR(20);

ALTER TABLE IF EXISTS books
    ADD COLUMN IF NOT EXISTS retrieval_index_message VARCHAR(500);

ALTER TABLE IF EXISTS books
    ADD COLUMN IF NOT EXISTS retrieval_index_updated_at TIMESTAMP;

UPDATE books
SET retrieval_index_status = 'PENDING'
WHERE retrieval_index_status IS NULL
   OR btrim(retrieval_index_status) = '';

ALTER TABLE IF EXISTS books
    ALTER COLUMN retrieval_index_status SET DEFAULT 'PENDING';
