# Ingestion Pipeline — Low-Level Design (LLD)

## 1. Purpose

This document describes the dispatcher and worker architecture used to asynchronously ingest uploaded PDF books in the Book Summarizer application.

The upload endpoint should persist the book and its ingestion job, return promptly, and allow the expensive PDF-processing workflow to run independently of the HTTP request.

The initial implementation uses Spring transaction synchronization and a bounded Spring task executor. It is a starter architecture, not a durable distributed queue.

## 2. Scope

The ingestion workflow is expected to:

1. Load the persisted ingestion job and associated book.
2. Update job/book lifecycle state.
3. Read the stored PDF.
4. Extract text.
5. Identify chapters, sections, and passages.
6. Persist canonical book structure.
7. Create retrieval chunks.
8. Generate embeddings.
9. Persist vectors and mappings in PostgreSQL/pgvector.
10. Mark the job and book as completed or failed.

The dispatcher and worker coordinate execution. PDF parsing, structure detection, chunking, and embedding belong in a separate ingestion pipeline component.

## 3. High-level architecture

```mermaid
flowchart TD
    U[User uploads PDF] --> C[BookController]
    C --> S[BookUploadService]
    S --> V[Validate PDF]
    V --> FS[Store PDF]
    S --> B[Persist Book]
    S --> J[Persist IngestionJob]
    J --> TX[Transaction Commit]
    TX --> D[IngestionDispatcher]
    D --> EX[ThreadPoolTaskExecutor]
    EX --> W[IngestionWorker]
    W --> P[BookIngestionPipeline]
    P --> E[Extract PDF text]
    E --> ST[Detect book structure]
    ST --> CH[Create retrieval chunks]
    CH --> EM[Generate embeddings]
    EM --> PG[(PostgreSQL + pgvector)]
    P --> STATE[Update ingestion status]
```

### Responsibilities by component

| Component | Responsibility |
|---|---|
| `BookController` | HTTP endpoint and request/response handling |
| `BookUploadService` | Upload use case, validation, storage, persistence, dispatch registration |
| `IngestionDispatcher` | Dispatch job only after successful transaction commit |
| `IngestionWorker` | Background orchestration for one job |
| `BookIngestionPipeline` | Actual document-processing workflow |
| `IngestionJobStateService` | Transactional lifecycle updates |
| `ThreadPoolTaskExecutor` | Bounded asynchronous task execution |
| PostgreSQL | Durable book/job metadata and canonical records |
| pgvector | Vector embeddings and retrieval index |

## 4. HLD and execution sequence

```mermaid
sequenceDiagram
    actor User
    participant Controller
    participant UploadService
    participant DB
    participant Dispatcher
    participant Executor
    participant Worker
    participant Pipeline

    User->>Controller: POST PDF
    Controller->>UploadService: uploadBook()
    UploadService->>DB: Save Book
    UploadService->>DB: Save IngestionJob
    UploadService->>Dispatcher: dispatchAfterCommit(jobId)
    Dispatcher->>DB: Register transaction callback
    UploadService-->>Controller: Upload response
    Controller-->>User: 202 Accepted

    Note over DB: Transaction commits

    DB-->>Dispatcher: afterCommit()
    Dispatcher->>Executor: Submit async invocation
    Executor->>Worker: Run processAsync(jobId)
    Worker->>DB: Set PROCESSING
    Worker->>Pipeline: process(jobId)
    Pipeline->>Pipeline: Extract, structure, chunk
    Pipeline->>Pipeline: Embed and persist
    Worker->>DB: Set COMPLETED
```

The HTTP response does not mean ingestion has completed. It means the upload was accepted and the job was recorded. The client should poll an ingestion-status endpoint or receive a future notification to learn the final outcome.

## 5. Dispatcher

### 5.1 Intent

The dispatcher is a thin coordinator that arranges for a persisted job to be handed to an execution mechanism after the upload transaction commits.

It does not parse PDFs, create embeddings, or implement ingestion business logic.

### 5.2 Contract

```java
package com.bookassistant.ingestion;

import java.util.UUID;

public interface IngestionDispatcher {
    void dispatchAfterCommit(UUID ingestionJobId);
}
```

### 5.3 Spring implementation

```java
package com.bookassistant.ingestion;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class IngestionDispatcherImpl implements IngestionDispatcher {

    private final IngestionWorker ingestionWorker;

    @Override
    public void dispatchAfterCommit(UUID ingestionJobId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()
                || !TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "Dispatch must be registered inside an active transaction");
        }

        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        ingestionWorker.processAsync(ingestionJobId);
                    }
                });
    }
}
```

### 5.4 Internal behavior

1. `BookUploadService` saves the `Book`.
2. It saves the `IngestionJob` in the same transaction.
3. It calls `dispatchAfterCommit(jobId)`.
4. The dispatcher registers a callback with Spring's transaction synchronization manager.
5. The upload transaction commits.
6. Spring invokes `afterCommit()`.
7. The dispatcher calls the worker's async method.
8. The worker invocation is intercepted by Spring's async proxy and submitted to the executor.

If the transaction rolls back, `afterCommit()` is not invoked.

**Important:** This callback solves the “worker starts before database commit” race. It does not guarantee durable delivery if the process crashes after commit but before task submission.

## 6. Worker

### 6.1 Intent

The worker orchestrates the lifecycle of a single ingestion job. It accepts a job identifier—not a `MultipartFile`—and reloads authoritative data from persistence.

### 6.2 Worker implementation

```java
package com.bookassistant.ingestion;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class IngestionWorker {

    private final IngestionJobStateService stateService;
    private final BookIngestionPipeline ingestionPipeline;

    @Async("bookIngestionExecutor")
    public void processAsync(UUID ingestionJobId) {
        log.info("Starting ingestion job {}", ingestionJobId);

        try {
            stateService.markProcessing(ingestionJobId);
            ingestionPipeline.process(ingestionJobId);
            stateService.markCompleted(ingestionJobId);

            log.info("Ingestion job {} completed", ingestionJobId);
        } catch (Exception exception) {
            log.error("Ingestion job {} failed", ingestionJobId, exception);

            try {
                stateService.markFailed(
                        ingestionJobId,
                        safeErrorMessage(exception));
            } catch (Exception statusException) {
                log.error("Could not persist failure state for job {}",
                        ingestionJobId, statusException);
            }
        }
    }

    private String safeErrorMessage(Exception exception) {
        String message = exception.getMessage();
        if (message == null || message.isBlank()) {
            return exception.getClass().getSimpleName();
        }
        return message.length() > 2000 ? message.substring(0, 2000) : message;
    }
}
```

### 6.3 Worker responsibilities

- Mark job/book as processing.
- Invoke the pipeline.
- Mark job/book as completed on success.
- Mark job/book as failed on an exception.
- Log job ID and error context.
- Avoid handling HTTP concerns.

The worker should not contain PDF parsing or vector-store implementation details. Those belong to the pipeline and its collaborators.

## 7. Transactional state service

Transactional state changes are kept in a separate Spring bean. This is intentional: Spring's default proxy-based transaction interception does not apply to self-invocation (a method calling another `@Transactional` method on the same instance).

```java
package com.bookassistant.ingestion;

import com.bookassistant.entity.Book;
import com.bookassistant.entity.IngestionJob;
import com.bookassistant.entity.IngestionJobStatus;
import com.bookassistant.entity.IngestionStatus;
import com.bookassistant.repository.BookRepository;
import com.bookassistant.repository.IngestionJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class IngestionJobStateService {

    private final IngestionJobRepository jobRepository;
    private final BookRepository bookRepository;

    @Transactional
    public void markProcessing(UUID jobId) {
        IngestionJob job = findJob(jobId);
        Book book = job.getBook();

        job.setStatus(IngestionJobStatus.PROCESSING);
        job.setStartedAt(Instant.now());
        book.setIngestionStatus(IngestionStatus.PROCESSING);

        jobRepository.save(job);
        bookRepository.save(book);
    }

    @Transactional
    public void markCompleted(UUID jobId) {
        IngestionJob job = findJob(jobId);
        Book book = job.getBook();

        job.setStatus(IngestionJobStatus.COMPLETED);
        job.setProgress(100);
        job.setCompletedAt(Instant.now());
        book.setIngestionStatus(IngestionStatus.COMPLETED);

        jobRepository.save(job);
        bookRepository.save(book);
    }

    @Transactional
    public void markFailed(UUID jobId, String errorMessage) {
        IngestionJob job = findJob(jobId);
        Book book = job.getBook();

        job.setStatus(IngestionJobStatus.FAILED);
        job.setErrorMessage(errorMessage);
        job.setCompletedAt(Instant.now());
        book.setIngestionStatus(IngestionStatus.FAILED);

        jobRepository.save(job);
        bookRepository.save(book);
    }

    private IngestionJob findJob(UUID jobId) {
        return jobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Ingestion job not found: " + jobId));
    }
}
```

For production, add explicit transition validation (e.g. only `QUEUED` or eligible `FAILED` jobs can transition to `PROCESSING`) and concurrency/claim protection.

## 8. Pipeline contract

```java
package com.bookassistant.ingestion;

import java.util.UUID;

public interface BookIngestionPipeline {
    void process(UUID ingestionJobId);
}
```

A concrete implementation should coordinate these stages:

1. Load job and book.
2. Resolve the stored PDF URI.
3. Extract page text using PDFBox.
4. Normalize text while retaining page locators.
5. Detect chapter and section boundaries.
6. Persist canonical passages and hierarchy.
7. Create retrieval chunks and `chunk_passages` mappings.
8. Generate embeddings.
9. Persist vectors and metadata in pgvector.
10. Report progress and return or throw a meaningful exception.

Keep each stage in its own service where appropriate, so the pipeline acts as an orchestrator rather than a monolithic class.

## 9. Executor configuration

```java
package com.bookassistant.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.Executor;

@Configuration
@EnableAsync
public class AsyncConfiguration {

    @Bean(name = "bookIngestionExecutor")
    public Executor bookIngestionExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("book-ingestion-");
        executor.initialize();
        return executor;
    }
}
```

Pool and queue values are example tuning values, not universal recommendations. PDF parsing and embedding workloads should be measured and tuned based on memory, CPU, embedding provider limits, and expected concurrency.

A bounded queue prevents unlimited task accumulation. Define a deliberate rejection policy and operational response for saturation rather than silently losing or ignoring tasks.

## 10. Java and Spring APIs

| API | Package | Concept and role |
|---|---|---|
| `TransactionSynchronizationManager` | `org.springframework.transaction.support` | Associates synchronization callbacks and transaction resources with the current thread's transaction context |
| `TransactionSynchronization` | `org.springframework.transaction.support` | Lifecycle callback interface; `afterCommit()` runs after successful commit |
| `@Transactional` | `org.springframework.transaction.annotation` | Declarative transaction boundary, typically implemented through Spring AOP proxies |
| `@Async` | `org.springframework.scheduling.annotation` | Submits a proxied method invocation to an asynchronous executor |
| `@EnableAsync` | `org.springframework.scheduling.annotation` | Enables Spring async method processing |
| `ThreadPoolTaskExecutor` | `org.springframework.scheduling.concurrent` | Configurable thread pool with task queue and lifecycle integration |
| `Executor` | `java.util.concurrent` | Java abstraction for submitting tasks for execution |
| `@Component` / `@Service` | `org.springframework.stereotype` | Registers classes as Spring-managed beans |
| Constructor injection | Spring DI | Makes dependencies explicit and supports testability and substitution |

### Transaction synchronization concept

Spring's imperative transaction context is commonly thread-bound. The synchronization manager allows callbacks to be registered with that transaction lifecycle.

`afterCommit()` is appropriate for “do this only if the transaction successfully commits.” It is not itself a durable messaging facility.

### Async proxy concept

Spring usually implements `@Async` through a proxy. The caller invokes the proxied bean; the proxy submits work to an executor. Calls made within the same class bypass that proxy, so async methods should be invoked from another Spring bean.

## 11. LLD patterns and principles

### Producer–Consumer

- Upload use case creates a job.
- Dispatcher hands work to an execution mechanism.
- Worker consumes the submitted task.
- In this implementation, the executor queue is in-memory, not durable.

### Command-like job representation

The persisted ingestion job ID identifies the requested operation. Passing an ID keeps dispatch payloads small and lets the worker reload authoritative state. This is command-like modeling; it need not be implemented as a formal Command class.

### Dependency inversion / interface-based polymorphism

`BookUploadService` depends on `IngestionDispatcher`, not a broker-specific implementation. Implementations can later use a local executor, broker, or outbox.

### Separation of concerns

- Upload service: use-case orchestration.
- Dispatcher: timing and handoff.
- Worker: job execution lifecycle.
- Pipeline: ingestion steps.
- State service: transactional status persistence.
- Executor: thread management.

## 12. HLD deployment evolution

### Initial single-instance design

```mermaid
flowchart LR
    API[Spring Boot API] --> DB[(PostgreSQL)]
    API --> EX[Local Executor]
    EX --> W[Worker]
    W --> DB
    W --> V[(pgvector)]
    API --> FS[PDF Storage]
    W --> FS
```

Easy to develop, but the executor queue is local and volatile.

### Durable future architecture

```mermaid
flowchart LR
    API[Upload Service] --> DB[(PostgreSQL)]
    API --> OUTBOX[Outbox row in same transaction]
    RELAY[Outbox Relay] --> MQ[Durable Message Broker]
    MQ --> CONSUMER[Ingestion Consumer / Worker]
    CONSUMER --> DB
    CONSUMER --> PIPE[Ingestion Pipeline]
    PIPE --> FS[PDF Object Storage]
    PIPE --> V[(PostgreSQL + pgvector)]
```

A transactional outbox atomically records the book/job and dispatch intent in the same database transaction. A relay publishes outbox messages to a durable broker. Consumers should still be idempotent because delivery is typically at-least-once.

## 13. Reliability considerations

### Transaction commit vs durable delivery

`afterCommit()` prevents dispatch before commit, but does not guarantee that a committed job will ever be dispatched. A crash between commit and executor submission can strand a queued job.

### Retry and idempotency

Retries can repeat work. Design stable IDs, uniqueness constraints, and upsert/replace semantics for passages, chunks, and embeddings. Record attempt count and failure details.

### Multiple application instances

Each instance has its own local executor. Do not assume local `@Async` coordinates work across replicas. Use durable queue consumer coordination or database job claiming/locking.

### Failure states

Consider:
- `QUEUED`
- `PROCESSING`
- `COMPLETED`
- `FAILED`
- optionally `RETRYING` or `CANCELLED`

Define valid state transitions and protect against duplicate execution.

### Observability

Log the ingestion job ID and book ID in every stage. Capture elapsed time, page count, chunk count, embedding failures, retries, and terminal state.

### Executor saturation

Use bounded capacity, metrics, and an explicit rejection policy. Submission failure after commit must be observable and recoverable.

## 14. Suggested tests

1. Dispatcher registers callback while transaction synchronization is active.
2. Worker is not called until `afterCommit()`.
3. Rollback does not dispatch.
4. Worker marks job and book `PROCESSING`.
5. Successful pipeline marks job/book `COMPLETED`.
6. Pipeline exception marks job/book `FAILED`.
7. Status persistence failure is logged and surfaced operationally.
8. Duplicate delivery does not corrupt canonical passages or vector mappings.
9. Executor saturation is handled and queued job remains recoverable.

## 15. Summary

The dispatcher coordinates **when** a job is handed off. The worker coordinates **how** one job is executed. The pipeline owns **what ingestion does**.

The current `afterCommit()` + `@Async` design is a clean learning and initial implementation for a single application instance. It should be upgraded with durable dispatch, job claiming, idempotency, retries, and monitoring before being relied upon for production-critical ingestion.


## 14. Mermaid flow diagram — dispatcher and worker lifecycle

This flow diagram shows the control path, including the transaction guard, post-commit handoff, worker lifecycle, and failure handling.

```mermaid
flowchart TD
    A[BookUploadService saves Book and IngestionJob] --> B{Active transaction<br/>and synchronization?}
    B -- No --> C[Throw IllegalStateException]
    B -- Yes --> D[Register afterCommit callback]
    D --> E{Transaction outcome}
    E -- Rollback --> F[Callback is not invoked]
    E -- Commit --> G[afterCommit callback runs]
    G --> H[Call IngestionWorker.processAsync jobId]
    H --> I[Spring @Async proxy submits task]
    I --> J{Executor accepts task?}
    J -- Rejected --> K[Log/report dispatch failure<br/>job remains persisted for recovery]
    J -- Accepted --> L[Worker starts]
    L --> M[Mark job and book PROCESSING]
    M --> N[Run BookIngestionPipeline]
    N --> O{Pipeline successful?}
    O -- Yes --> P[Mark job and book COMPLETED]
    O -- No --> Q[Log exception]
    Q --> R[Persist FAILED status and safe error]
    R --> S[Operational retry/recovery path]
```

### Flow notes

- The transaction guard ensures dispatch registration occurs inside a real transaction with synchronization enabled.
- A rollback prevents the callback from running, so an uncommitted job is not processed.
- Executor rejection or a process crash after commit can leave a persisted job queued but not running. A scheduled recovery scanner or, preferably, a transactional outbox with a durable broker closes this reliability gap.
- The worker should be idempotent and should use job claiming/locking or optimistic state transitions if multiple application instances can process jobs.
