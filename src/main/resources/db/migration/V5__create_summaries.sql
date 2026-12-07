CREATE TABLE summaries (
                           id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                           book_id UUID NOT NULL
                               REFERENCES books(id) ON DELETE CASCADE,

                           scope_type VARCHAR(20) NOT NULL,

                           chapter_id UUID
                               REFERENCES chapters(id) ON DELETE CASCADE,

                           section_id UUID
                               REFERENCES sections(id) ON DELETE CASCADE,

                           passage_id UUID
                               REFERENCES passages(id) ON DELETE CASCADE,

                           summary_type VARCHAR(30) NOT NULL,

                           content TEXT NOT NULL,

                           model_name VARCHAR(200) NOT NULL,
                           prompt_version VARCHAR(50) NOT NULL,
                           source_version VARCHAR(50),

                           status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED',

                           created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                           CONSTRAINT chk_summary_scope
                               CHECK (
                                   (
                                       scope_type = 'BOOK'
                                           AND chapter_id IS NULL
                                           AND section_id IS NULL
                                           AND passage_id IS NULL
                                       )
                                       OR
                                   (
                                       scope_type = 'CHAPTER'
                                           AND chapter_id IS NOT NULL
                                           AND section_id IS NULL
                                           AND passage_id IS NULL
                                       )
                                       OR
                                   (
                                       scope_type = 'SECTION'
                                           AND chapter_id IS NULL
                                           AND section_id IS NOT NULL
                                           AND passage_id IS NULL
                                       )
                                       OR
                                   (
                                       scope_type = 'PASSAGE'
                                           AND chapter_id IS NULL
                                           AND section_id IS NULL
                                           AND passage_id IS NOT NULL
                                       )
                                   ),

                           CONSTRAINT chk_summary_type
                               CHECK (
                                   summary_type IN (
                                                    'BRIEF',
                                                    'DETAILED',
                                                    'THEMATIC',
                                                    'ANALYTICAL'
                                       )
                                   ),

                           CONSTRAINT chk_summary_status
                               CHECK (
                                   status IN (
                                              'PENDING',
                                              'GENERATING',
                                              'COMPLETED',
                                              'FAILED'
                                       )
                                   )
);

CREATE INDEX idx_summaries_book
    ON summaries(book_id);

CREATE INDEX idx_summaries_chapter
    ON summaries(chapter_id);

CREATE INDEX idx_summaries_section
    ON summaries(section_id);

CREATE INDEX idx_summaries_passage
    ON summaries(passage_id);

CREATE INDEX idx_summaries_scope_type
    ON summaries(scope_type, summary_type);