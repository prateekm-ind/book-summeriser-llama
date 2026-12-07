# Book Summariser

A book-centric AI application for ingesting documents, preserving their structure, generating comprehensive summaries, answering questions, and returning traceable citations.

## Contents

- [Overview](#overview)
- [Design principles](#design-principles)
- [Technology stack](#technology-stack)
- [Architecture](#architecture)
- [Data model](#data-model)
- [Mermaid ER diagram](#mermaid-er-diagram)
- [Ingestion and query flows](#ingestion-and-query-flows)
- [Summary strategy](#summary-strategy)
- [Search and citations](#search-and-citations)
- [Database and migrations](#database-and-migrations)
- [Important implementation considerations](#important-implementation-considerations)

## Overview

The application accepts book files (PDF, EPUB, TXT, DOCX), extracts and structures their content, creates retrieval chunks and embeddings, and supports:

- Whole-book summaries
- Chapter, section, and passage summaries
- Brief, detailed, thematic, and analytical summary styles
- Grounded question answering with source citations
- Conversation history
- Re-ingestion and re-embedding workflows

**Important:** Each `books` record represents one logical book and one edition/source document. There is no separate `book_editions` table in this model.

## Design principles

1. **Keep source truth separate from AI search data.** Canonical passages preserve book structure; retrieval chunks are optimized for model search.
2. **Keep derived artifacts versioned.** Summaries record model, prompt, and source versions. Chunks record chunking and embedding model information.
3. **Make answers auditable.** Persist citations independently from answer text.
4. **Support whole-book synthesis.** Do not treat top-K semantic search results as a complete representation of a book.
5. **Use one relational platform initially.** PostgreSQL stores application data; pgvector adds vector similarity search.
6. **Track long-running work.** Ingestion jobs expose progress, retries, and failures.

## Technology stack

| Component | Responsibility |
|---|---|
| Spring Boot / Spring AI | Application APIs, orchestration, LLM integration, retrieval |
| PostgreSQL | Relational metadata, canonical content, summaries, chats, jobs |
| pgvector | Embedding storage and vector similarity |
| HNSW index | Approximate nearest-neighbour vector search |
| Flyway | Versioned database migrations |
| Llama-compatible chat model | Answer and summary generation |
| Embedding model | Converts chunks to vectors; can be distinct from chat model |
| Object storage or filesystem | Stores original PDF/EPUB/etc.; DB stores source URI |

Choose an embedding dimension that exactly matches the selected embedding model. `VECTOR(768)` in example migrations is a placeholder, not a universal default.

## Architecture

```mermaid
flowchart TD
    U[User / Client] --> API[Spring Boot API]
    API --> Planner[Query Planner / Task Router]
    API --> ChatDB[(PostgreSQL)]

    Upload[Book Upload] --> Ingest[Ingestion Pipeline]
    Ingest --> Extract[Text Extraction + Layout]
    Extract --> Structure[Chapter / Section Detection]
    Structure --> Passages[Canonical Passage Creation]
    Passages --> Chunk[Chunking + Passage Mapping]
    Chunk --> Embed[Embedding Generation]
    Embed --> PGV[(PostgreSQL + pgvector)]
    Ingest --> Jobs[Ingestion Job Tracking]
    Jobs --> ChatDB

    Planner -->|Whole-book summary| SummaryFlow[Hierarchical / Full-scope Synthesis]
    Planner -->|Chapter or section summary| Scope[Scoped Content Retrieval]
    Planner -->|Question answering| Retrieve[Hybrid / Semantic Retrieval]
    Retrieve --> PGV
    Scope --> PGV
    SummaryFlow --> LLM[LLM]
    Retrieve --> LLM
    Scope --> LLM
    LLM --> Answer[Answer + Evidence]
    Answer --> Cite[Citation Assembly]
    Cite --> ChatDB
    Cite --> U
```

### Components

- **API layer:** Accepts uploads and chat requests, returns results, and manages conversation context.
- **Query planner:** Classifies intent and selects the correct processing strategy (whole-book summary, scoped summary, passage explanation, or Q&A).
- **Ingestion pipeline:** Extracts text and locators, detects structure, creates passages and chunks, generates embeddings, and records job status.
- **PostgreSQL + pgvector:** Holds structured data and vectors together.
- **LLM orchestration:** Produces summaries or answers using the appropriate content scope.
- **Citation assembly:** Connects generated output to passages and/or retrieval chunks for source attribution.

## Data model

### Source and canonical structure

- `books`: Metadata, source URI/hash, format, page count, and overall ingestion status.
- `chapters`: Ordered chapter records and source boundaries.
- `sections`: Nested subdivisions of chapters.
- `passages`: Canonical source units (paragraphs, verses, quotes, tables, etc.) with source locators.

### Retrieval representation

- `retrieval_chunks`: Search-optimized text, chunk index, token count, embedding, embedding model, chunking version, and metadata.
- `chunk_passages`: Mapping from retrieval chunks to the canonical passages that contributed to them. This supports overlap, passage reconstruction, and citations.

### AI-generated artifacts

- `summaries`: Summary text scoped to a book, chapter, section, or passage. Stores summary style, model, prompt/source version, status, and timestamp.

### User interaction

- `conversations`: Chat session and optional book context.
- `chat_messages`: Ordered messages, role, content, model/token information, status, and metadata.
- `answer_citations`: Evidence attached to assistant messages, with passage/chunk references, quote, offsets, order, and optional relevance score.

### Background processing

- `ingestion_jobs`: Full ingestion, reprocessing, and re-embedding jobs, with status, progress, retries, errors, and timestamps.

## Mermaid ER diagram

```mermaid
erDiagram
    BOOKS ||--o{ CHAPTERS : contains
    CHAPTERS ||--o{ SECTIONS : organizes
    SECTIONS o|--o{ SECTIONS : nests
    CHAPTERS ||--o{ PASSAGES : contains
    SECTIONS o|--o{ PASSAGES : groups

    BOOKS ||--o{ RETRIEVAL_CHUNKS : indexes
    CHAPTERS o|--o{ RETRIEVAL_CHUNKS : contextualizes
    SECTIONS o|--o{ RETRIEVAL_CHUNKS : contextualizes
    RETRIEVAL_CHUNKS ||--o{ CHUNK_PASSAGES : maps
    PASSAGES ||--o{ CHUNK_PASSAGES : represented_by

    BOOKS ||--o{ SUMMARIES : has
    CHAPTERS o|--o{ SUMMARIES : summarized
    SECTIONS o|--o{ SUMMARIES : summarized
    PASSAGES o|--o{ SUMMARIES : summarized

    BOOKS o|--o{ CONVERSATIONS : context_for
    CONVERSATIONS ||--o{ CHAT_MESSAGES : contains
    CHAT_MESSAGES ||--o{ ANSWER_CITATIONS : cites
    RETRIEVAL_CHUNKS o|--o{ ANSWER_CITATIONS : evidence
    PASSAGES o|--o{ ANSWER_CITATIONS : evidence

    BOOKS ||--o{ INGESTION_JOBS : processed_by

    BOOKS {
        uuid id PK
        string title
        string author
        string source_type
        string source_uri
        string file_hash
        string ingestion_status
    }
    CHAPTERS {
        uuid id PK
        uuid book_id FK
        int chapter_number
        string title
        int start_page
        int end_page
    }
    SECTIONS {
        uuid id PK
        uuid chapter_id FK
        uuid parent_section_id FK
        int ordinal
        string title
    }
    PASSAGES {
        uuid id PK
        uuid chapter_id FK
        uuid section_id FK
        int passage_number
        string passage_type
        string content
        json locator
    }
    RETRIEVAL_CHUNKS {
        uuid id PK
        uuid book_id FK
        uuid chapter_id FK
        uuid section_id FK
        int chunk_index
        string chunk_text
        vector embedding
        string embedding_model
        string chunking_version
    }
    CHUNK_PASSAGES {
        uuid chunk_id PK, FK
        uuid passage_id PK, FK
        int passage_order
    }
    SUMMARIES {
        uuid id PK
        uuid book_id FK
        string scope_type
        uuid chapter_id FK
        uuid section_id FK
        uuid passage_id FK
        string summary_type
        string model_name
        string prompt_version
        string source_version
    }
    CONVERSATIONS {
        uuid id PK
        uuid book_id FK
        uuid user_id
        string title
        string status
    }
    CHAT_MESSAGES {
        uuid id PK
        uuid conversation_id FK
        int sequence_number
        string role
        text content
        string model_name
    }
    ANSWER_CITATIONS {
        uuid id PK
        uuid message_id FK
        uuid chunk_id FK
        uuid passage_id FK
        string cited_quote
        float relevance_score
    }
    INGESTION_JOBS {
        uuid id PK
        uuid book_id FK
        string job_type
        string status
        int progress_percent
        int retry_count
    }
```

> Mermaid ER syntax expresses relationships at a conceptual level. Optional polymorphic summary/citation references and cross-book consistency rules require additional database constraints or service validation.

## Ingestion and query flows

### Book ingestion

```mermaid
flowchart TD
    A[Upload document] --> B[Create books record]
    B --> C[Create ingestion job]
    C --> D[Extract text and page/layout locations]
    D --> E[Detect chapters and nested sections]
    E --> F[Create canonical passages]
    F --> G[Create retrieval chunks]
    G --> H[Map chunks to passages]
    H --> I[Generate embeddings]
    I --> J[Persist vectors and indexes]
    J --> K[Mark job and book completed]
    K --> L[Optional: generate/cache hierarchical summaries]
```

### User query

```mermaid
flowchart TD
    Q[User request] --> P[Query planner]
    P -->|Book-wide summary| B[Process entire book or chapter summaries]
    P -->|Chapter / section summary| S[Load all content in requested scope]
    P -->|Q&A| R[Semantic and/or hybrid retrieval]
    P -->|Passage explanation| X[Resolve canonical passage]
    B --> L[LLM synthesis]
    S --> L
    R --> L
    X --> L
    L --> A[Draft answer]
    A --> C[Resolve supporting chunks/passages]
    C --> M[Persist message and citations]
    M --> O[Return answer with source references]
```

## Summary strategy

The query planner should distinguish **scope** from **retrieval**:

- **Whole-book summary:** Cover the complete source. For large books, summarize each chapter or section, then synthesize those summaries into a book-level result. Ensure all chapters are represented and preserve major themes, development, conclusions, and relationships.
- **Chapter/section summary:** Use all content within the requested scope, not merely the top few similarity matches.
- **Passage summary/explanation:** Resolve the exact canonical passage and optionally include surrounding context.
- **Question answering:** Retrieve a focused set of relevant chunks; use lexical search as well as vector similarity when useful.

Summaries are stored as derived records and can be regenerated when the source, prompt, or model changes.

## Search and citations

Vector similarity supports meaning-based retrieval. PostgreSQL full-text search can supplement it for exact phrases, names, terminology, and lexical matches. A hybrid ranking strategy can combine both.

When answering:

1. Retrieve relevant chunks.
2. Use `chunk_passages` to trace each chunk back to canonical source passages.
3. Preserve source locators and optionally a concise quoted excerpt.
4. Store citation records linked to the assistant message.
5. Return citations that the UI can open or navigate to.

A citation should be grounded in actual source text. Similarity scores are retrieval signals, not proof that a statement is supported.

## Database and migrations

Use Flyway migrations under:

```text
src/main/resources/db/migration/
  V1__create_extensions.sql
  V2__create_books.sql
  V3__create_chapters_sections_passages.sql
  V4__create_retrieval_chunks.sql
  V5__create_summaries.sql
  V6__create_conversations_and_messages.sql
  V7__create_citations_and_ingestion_jobs.sql
```

Recommended Hibernate setting:

```properties
spring.jpa.hibernate.ddl-auto=validate
spring.flyway.enabled=true
```

Flyway owns schema creation and evolution; Hibernate validates mappings. Once a migration has been applied in a persistent environment, treat it as immutable and add a new migration for changes.

## Important implementation considerations

- **Vector dimensions:** Match `VECTOR(n)` to the actual embedding model output.
- **Embedding model identity:** Persist the model name/version; re-embedding may be required after model changes.
- **Cross-entity integrity:** Enforce that chapter, section, passage, chunk, and summary references all belong to the same book. Simple independent foreign keys do not guarantee this.
- **Summary scope constraints:** Ensure exactly the relevant target ID is populated for each `scope_type`.
- **Idempotent ingestion:** Retried jobs should not create duplicate chapters, passages, chunks, or embeddings.
- **Message ordering:** Allocate `sequence_number` transactionally under concurrent requests.
- **`updated_at`:** Update it through application logic or a database trigger.
- **Source storage:** Store original documents outside PostgreSQL where appropriate and retain stable source URIs.
- **Retention:** Review cascading deletes and chat/source retention policies before production.
- **Indexes:** HNSW accelerates approximate vector search; add GIN full-text indexes if hybrid search is implemented.
- **Observability:** Log job stages, model versions, failures, token usage, and latency without leaking private source text unnecessarily.

## Suggested project structure

```text
src/main/
├── java/.../
│   ├── api/                 # REST controllers and DTOs
│   ├── book/                # Book metadata and source handling
│   ├── ingestion/            # Extraction, structure, passage and chunk pipeline
│   ├── retrieval/            # Vector/lexical search and ranking
│   ├── summary/               # Scope-aware summary orchestration
│   ├── chat/                  # Conversations, messages, query planner
│   ├── citation/              # Evidence and citation assembly
│   └── config/                # Spring AI, database, model configuration
└── resources/
    └── db/migration/          # Flyway SQL migrations
```

## Design in one sentence

**Canonical source structure remains the truth; retrieval chunks and embeddings are replaceable indexes; summaries are versioned derivatives; and messages retain explicit evidence links.**
