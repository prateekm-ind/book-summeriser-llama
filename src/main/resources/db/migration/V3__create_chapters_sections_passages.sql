CREATE TABLE chapters (
                          id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                          book_id UUID NOT NULL
                              REFERENCES books(id) ON DELETE CASCADE,

                          chapter_number INTEGER NOT NULL,
                          title VARCHAR(500),

                          start_page INTEGER,
                          end_page INTEGER,

                          start_offset BIGINT,
                          end_offset BIGINT,

                          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                          CONSTRAINT uq_chapter_book_number
                              UNIQUE (book_id, chapter_number),

                          CONSTRAINT chk_chapter_number
                              CHECK (chapter_number > 0),

                          CONSTRAINT chk_chapter_pages
                              CHECK (
                                  start_page IS NULL
                                      OR end_page IS NULL
                                      OR end_page >= start_page
                                  )
);

CREATE INDEX idx_chapters_book
    ON chapters(book_id);


CREATE TABLE sections (
                          id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                          chapter_id UUID NOT NULL
                              REFERENCES chapters(id) ON DELETE CASCADE,

                          parent_section_id UUID
                              REFERENCES sections(id) ON DELETE CASCADE,

                          title VARCHAR(500),
                          ordinal INTEGER NOT NULL,

                          start_page INTEGER,
                          end_page INTEGER,

                          start_offset BIGINT,
                          end_offset BIGINT,

                          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                          CONSTRAINT chk_section_ordinal
                              CHECK (ordinal > 0)
);

CREATE INDEX idx_sections_chapter
    ON sections(chapter_id);

CREATE INDEX idx_sections_parent
    ON sections(parent_section_id);



CREATE TABLE passages (
                          id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                          chapter_id UUID NOT NULL
                              REFERENCES chapters(id) ON DELETE CASCADE,

                          section_id UUID
                                          REFERENCES sections(id) ON DELETE SET NULL,

                          passage_number INTEGER,
                          passage_type VARCHAR(30) NOT NULL DEFAULT 'PARAGRAPH',

                          content TEXT NOT NULL,

                          start_page INTEGER,
                          end_page INTEGER,

                          start_offset BIGINT,
                          end_offset BIGINT,

                          locator JSONB,

                          created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                          CONSTRAINT chk_passage_type
                              CHECK (
                                  passage_type IN (
                                                   'PARAGRAPH',
                                                   'VERSE',
                                                   'QUOTE',
                                                   'TABLE',
                                                   'OTHER'
                                      )
                                  )
);

CREATE INDEX idx_passages_chapter
    ON passages(chapter_id);

CREATE INDEX idx_passages_section
    ON passages(section_id);

CREATE INDEX idx_passages_locator
    ON passages USING GIN(locator);
