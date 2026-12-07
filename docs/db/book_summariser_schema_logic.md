# Book Summariser — Data Schema Logic

## 1. Purpose

The schema supports a book-focused AI application that can:

- Ingest books from PDF, EPUB, TXT, or DOCX.
- Preserve the book's canonical structure and source locations.
- Build retrieval-optimized chunks and embeddings for semantic search.
- Generate summaries at book, chapter, section, and passage levels.
- Answer questions with traceable citations.
- Maintain chat conversations and ingestion job state.
- Reprocess content or embeddings while retaining useful provenance.

The central design principle is to **separate canonical source content, retrieval representations, generated summaries, and conversational output**. Each serves a different purpose and should not be conflated.

## 2. Main data layers

### A. Book and source metadata

`books` represents one logical book and, by application design, one edition/source document per book record.

It stores identifying information (title, author, ISBN, language), source details (file type and URI, hash, page count), ingestion state, and timestamps.

The actual PDF/EPUB/etc. should normally live in object storage or a managed filesystem. The database stores its URI and metadata rather than the entire binary.

The file hash can help detect duplicate uploads or unchanged source files.

### B. Canonical book structure

The hierarchy is:

```text
Book
 └── Chapter
      └── Section (optionally nested)
           └── Passage
```

- `chapters` preserve chapter numbering, titles, and source boundaries.
- `sections` represent subdivisions within a chapter and can have parent sections for nested headings.
- `passages` are canonical, addressable pieces of source text—such as paragraphs, verses, quotations, tables, or other content.

Passages are the stable source units used for navigation, precise attribution, and citation. Their page/offset/locator metadata helps map extracted text back to the original document. A locator may include both physical PDF page index and printed page label, or domain-specific coordinates such as verse ranges.

A passage may belong to a section, but it always belongs to a chapter.

### C. Retrieval representation

`retrieval_chunks` stores text segments optimized for AI retrieval, not necessarily identical to paragraphs or passages.

A chunk can span multiple passages or split a passage. Chunking is driven by model context limits and retrieval quality; canonical passages are driven by the source structure. Keeping them separate allows chunking strategies to change without losing the original book organization.

Each chunk stores:

- Book and optional chapter/section references.
- Stable chunk index for a chunking version.
- Text, token count, embedding, embedding-model name, and chunking-version identifier.
- Optional metadata.

The vector column supports nearest-neighbour semantic search. The HNSW index accelerates approximate vector search. Its vector dimension must match the selected embedding model.

`chunk_passages` is the bridge between chunks and canonical passages. It records which passages contribute to a chunk and in what order, optionally with source offsets. This mapping supports citations and source reconstruction even when chunks overlap or cross passage boundaries.

### D. Generated summaries

`summaries` stores generated summaries as derived artifacts rather than overwriting source text.

A summary is associated with one scope:

- `BOOK`
- `CHAPTER`
- `SECTION`
- `PASSAGE`

It also records a summary style, such as brief, detailed, thematic, or analytical, plus model, prompt version, source version, status, and creation time.

This enables caching, regeneration, comparison, and traceability when prompts, models, or source content change. The scope constraints ensure the summary points to the appropriate target. Application-level validation (or stronger composite foreign keys) should ensure the referenced target belongs to the specified book.

**Whole-book summaries should not be produced by simply taking top-K similar chunks.** A comprehensive book summary should process the book-wide content—often through chapter/section summaries followed by a synthesis pass—so important material is not omitted merely because it is not semantically close to one query.

### E. Conversations and messages

`conversations` groups a user's chat session and may optionally associate it with a book.

`chat_messages` stores ordered messages within a conversation, including role, content, model and token usage, status, metadata, and timestamps.

The unique `(conversation_id, sequence_number)` constraint prevents duplicate sequence positions. Sequence assignment should be performed transactionally to avoid concurrent writers allocating the same number.

The `user_id` is intentionally not tied to a users table until an authentication/user schema is introduced.

### F. Answer citations

`answer_citations` records source evidence attached to a message.

A citation can refer to a retrieval chunk, a canonical passage, or both. It may preserve a quoted excerpt, offsets, relevance score, and display order.

This separates the assistant's answer text from its supporting evidence. It makes citations inspectable and supports UI features such as “show source,” quoted passages, and links to original pages.

The source constraint requires at least one of chunk or passage to be present. If both are stored, the application should ensure they refer to compatible source material.

### G. Ingestion jobs

`ingestion_jobs` tracks asynchronous processing independently from the book's high-level ingestion status.

It records job type (full ingestion, reprocessing, re-embedding), status, current step, progress, retries, errors, and lifecycle timestamps.

This makes long-running ingestion observable and recoverable. A book can be uploaded first, then processed through extraction, structure detection, passage creation, chunking, embedding, and indexing while the job status reflects progress.

## 3. End-to-end lifecycle

```text
Upload source file
      |
      v
Create books record + ingestion job
      |
      v
Extract text and source locations
      |
      v
Detect chapters / sections
      |
      v
Create canonical passages
      |
      v
Create retrieval chunks + chunk_passages mappings
      |
      v
Generate embeddings and persist vectors
      |
      v
Mark ingestion completed
      |
      +--> Generate/cache book or chapter summaries as needed
      |
      v
User asks a question
      |
      v
Query planner selects task and scope
      |
      +--> Whole-book summary: comprehensive/hierarchical synthesis
      |
      +--> Chapter/section summary: process relevant scope
      |
      +--> Q&A: retrieve relevant chunks, optionally hybrid-search
      |
      v
LLM produces answer
      |
      v
Persist message and supporting citations
```

## 4. Why PostgreSQL + pgvector

PostgreSQL stores relational data, metadata, status, source mappings, and conversation records in one system. The `vector` extension adds vector similarity operations and HNSW indexing.

This avoids introducing a separate vector database for an initial implementation. PostgreSQL full-text search can later be combined with vector similarity for hybrid retrieval (lexical + semantic), especially useful for names, exact phrases, and technical terms.

## 5. Important integrity and operational considerations

- **Embedding dimension:** `VECTOR(768)` is only an example. Set it to the actual embedding model dimension. If multiple incompatible dimensions must coexist, plan separate columns/tables or a model-aware strategy.
- **Cross-reference consistency:** Simple foreign keys do not prove that a chunk's `chapter_id` belongs to its `book_id`, or that a summary target belongs to the declared book. Validate in services or use composite keys/FKs.
- **Migration discipline:** Flyway migration files are immutable once applied in shared or persistent environments. Make later changes in new migrations (for example, V8), not by editing an already-applied migration.
- **Schema ownership:** Use Flyway for DDL and configure Hibernate with `ddl-auto=validate`, rather than letting Hibernate create or update production schema.
- **Timestamps:** `updated_at` does not update automatically without application logic or a trigger.
- **Deletion behavior:** Cascades remove dependent book content and conversation messages where specified. Review retention requirements before using cascades in production.
- **Search evolution:** Add PostgreSQL full-text search and hybrid-ranking logic when exact lexical matching becomes important.
- **Versioning:** Keep source, chunking, embedding, prompt, and model versions identifiable so derived data can be invalidated or regenerated safely.
- **Concurrency:** Make ingestion retries idempotent and allocate message sequence numbers transactionally.

## 6. Entity relationship overview

```text
books
 ├── chapters
 │    ├── sections (nested)
 │    └── passages
 ├── retrieval_chunks
 │    └── chunk_passages ── passages
 ├── summaries
 ├── conversations
 │    └── chat_messages
 │         └── answer_citations
 │              ├── retrieval_chunks
 │              └── passages
 └── ingestion_jobs
```

## 7. Design summary

The schema deliberately maintains four distinct concepts:

1. **Source truth:** book, chapter, section, and passage records.
2. **Search index representation:** chunks, embeddings, and chunk-to-passage mappings.
3. **Derived AI artifacts:** versioned summaries.
4. **User interaction and evidence:** conversations, messages, citations, and processing jobs.

This separation makes the application adaptable: source structure remains stable while chunking, embedding models, summary prompts, and retrieval strategies can evolve independently.
