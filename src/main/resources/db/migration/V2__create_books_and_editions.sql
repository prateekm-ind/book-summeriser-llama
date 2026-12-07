CREATE TABLE books (
                       id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                       title VARCHAR(500) NOT NULL,
                       author VARCHAR(300),
                       isbn VARCHAR(20),
                       language VARCHAR(50),
                       description TEXT,

                       source_type VARCHAR(20) NOT NULL,
                       source_uri TEXT NOT NULL,
                       file_hash VARCHAR(128),
                       page_count INTEGER,

                       ingestion_status VARCHAR(30) NOT NULL DEFAULT 'PENDING',

                       created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                       updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                       CONSTRAINT chk_books_source_type
                           CHECK (source_type IN ('PDF', 'EPUB', 'TXT', 'DOCX')),

                       CONSTRAINT chk_books_ingestion_status
                           CHECK (
                               ingestion_status IN (
                                                    'PENDING',
                                                    'PROCESSING',
                                                    'COMPLETED',
                                                    'FAILED'
                                   )
                               ),

                       CONSTRAINT chk_books_page_count
                           CHECK (page_count IS NULL OR page_count > 0)
);

CREATE INDEX idx_books_title
    ON books(title);

CREATE INDEX idx_books_file_hash
    ON books(file_hash);

CREATE INDEX idx_books_ingestion_status
    ON books(ingestion_status);