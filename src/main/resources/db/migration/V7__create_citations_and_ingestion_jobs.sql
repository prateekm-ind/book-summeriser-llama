CREATE TABLE answer_citations (
                                  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                  message_id UUID NOT NULL
                                      REFERENCES chat_messages(id) ON DELETE CASCADE,

                                  citation_order INTEGER NOT NULL,

                                  chunk_id UUID
                                      REFERENCES retrieval_chunks(id) ON DELETE SET NULL,

                                  passage_id UUID
                                      REFERENCES passages(id) ON DELETE SET NULL,

                                  cited_quote TEXT,

                                  source_start_offset BIGINT,
                                  source_end_offset BIGINT,

                                  relevance_score DOUBLE PRECISION,

                                  created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                                  CONSTRAINT uq_citation_order
                                      UNIQUE (message_id, citation_order),

                                  CONSTRAINT chk_citation_source
                                      CHECK (
                                          chunk_id IS NOT NULL
                                              OR passage_id IS NOT NULL
                                          ),

                                  CONSTRAINT chk_citation_order
                                      CHECK (citation_order >= 0),

                                  CONSTRAINT chk_citation_relevance
                                      CHECK (
                                          relevance_score IS NULL
                                              OR relevance_score BETWEEN 0 AND 1
                                          )
);

CREATE INDEX idx_citations_message
    ON answer_citations(message_id);

CREATE INDEX idx_citations_chunk
    ON answer_citations(chunk_id);

CREATE INDEX idx_citations_passage
    ON answer_citations(passage_id);



CREATE TABLE ingestion_jobs (
                                id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                                book_id UUID NOT NULL
                                    REFERENCES books(id) ON DELETE CASCADE,

                                job_type VARCHAR(30) NOT NULL DEFAULT 'FULL_INGESTION',

                                status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

                                current_step VARCHAR(100),

                                progress_percent INTEGER NOT NULL DEFAULT 0,

                                retry_count INTEGER NOT NULL DEFAULT 0,

                                error_message TEXT,

                                started_at TIMESTAMPTZ,
                                completed_at TIMESTAMPTZ,

                                created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                                updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                                CONSTRAINT chk_ingestion_job_type
                                    CHECK (
                                        job_type IN (
                                                     'FULL_INGESTION',
                                                     'REPROCESS',
                                                     'REEMBED'
                                            )
                                        ),

                                CONSTRAINT chk_ingestion_job_status
                                    CHECK (
                                        status IN (
                                                   'PENDING',
                                                   'RUNNING',
                                                   'COMPLETED',
                                                   'FAILED',
                                                   'CANCELLED'
                                            )
                                        ),

                                CONSTRAINT chk_ingestion_progress
                                    CHECK (progress_percent BETWEEN 0 AND 100),

                                CONSTRAINT chk_ingestion_retry
                                    CHECK (retry_count >= 0)
);

CREATE INDEX idx_ingestion_jobs_book
    ON ingestion_jobs(book_id);

CREATE INDEX idx_ingestion_jobs_status
    ON ingestion_jobs(status);

CREATE INDEX idx_ingestion_jobs_created
    ON ingestion_jobs(created_at DESC);



