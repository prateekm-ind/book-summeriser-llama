CREATE TABLE retrieval_chunks (
                                  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                  book_id UUID NOT NULL
                                      REFERENCES books(id) ON DELETE CASCADE,

                                  chapter_id UUID
                                      REFERENCES chapters(id) ON DELETE CASCADE,

                                  section_id UUID
                                               REFERENCES sections(id) ON DELETE SET NULL,

                                  chunk_index INTEGER NOT NULL,

                                  chunk_text TEXT NOT NULL,
                                  token_count INTEGER,

                                  embedding VECTOR(768),

                                  embedding_model VARCHAR(200) NOT NULL,
                                  chunking_version VARCHAR(50) NOT NULL,

                                  metadata JSONB,

                                  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                                  CONSTRAINT chk_chunk_index
                                      CHECK (chunk_index >= 0),

                                  CONSTRAINT chk_chunk_token_count
                                      CHECK (token_count IS NULL OR token_count > 0),

                                  CONSTRAINT uq_chunk_version
                                      UNIQUE (book_id, chunking_version, chunk_index)
);

CREATE INDEX idx_chunks_book_chapter
    ON retrieval_chunks(book_id, chapter_id);

CREATE INDEX idx_chunks_section
    ON retrieval_chunks(section_id);

CREATE INDEX idx_chunks_metadata
    ON retrieval_chunks USING GIN(metadata);

CREATE INDEX idx_chunks_embedding_hnsw
    ON retrieval_chunks
    USING HNSW (embedding vector_cosine_ops);