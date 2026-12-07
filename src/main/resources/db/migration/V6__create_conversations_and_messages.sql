CREATE TABLE conversations (
                               id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                               user_id UUID,

                               book_id UUID
                                                      REFERENCES books(id) ON DELETE SET NULL,

                               title VARCHAR(500),

                               status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

                               created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                               updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                               CONSTRAINT chk_conversation_status
                                   CHECK (
                                       status IN (
                                                  'ACTIVE',
                                                  'ARCHIVED',
                                                  'DELETED'
                                           )
                                       )
);

CREATE INDEX idx_conversations_user
    ON conversations(user_id);

CREATE INDEX idx_conversations_book
    ON conversations(book_id);

CREATE INDEX idx_conversations_updated
    ON conversations(updated_at DESC);





CREATE TABLE chat_messages (
                               id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

                               conversation_id UUID NOT NULL
                                   REFERENCES conversations(id) ON DELETE CASCADE,

                               sequence_number BIGINT NOT NULL,

                               role VARCHAR(20) NOT NULL,

                               content TEXT NOT NULL,

                               model_name VARCHAR(200),

                               prompt_tokens INTEGER,
                               completion_tokens INTEGER,

                               status VARCHAR(20) NOT NULL DEFAULT 'COMPLETED',

                               metadata JSONB,

                               created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

                               CONSTRAINT uq_message_sequence
                                   UNIQUE (conversation_id, sequence_number),

                               CONSTRAINT chk_message_role
                                   CHECK (
                                       role IN (
                                                'USER',
                                                'ASSISTANT',
                                                'SYSTEM',
                                                'TOOL'
                                           )
                                       ),

                               CONSTRAINT chk_message_status
                                   CHECK (
                                       status IN (
                                                  'PENDING',
                                                  'GENERATING',
                                                  'COMPLETED',
                                                  'FAILED'
                                           )
                                       ),

                               CONSTRAINT chk_message_tokens
                                   CHECK (
                                       (prompt_tokens IS NULL OR prompt_tokens >= 0)
                                           AND
                                       (completion_tokens IS NULL OR completion_tokens >= 0)
                                       )
);

CREATE INDEX idx_messages_conversation_sequence
    ON chat_messages(conversation_id, sequence_number);

CREATE INDEX idx_messages_created_at
    ON chat_messages(created_at);

CREATE INDEX idx_messages_metadata
    ON chat_messages USING GIN(metadata);