# Spring `@Async` — Conceptual and Low-Level Design (LLD)

## 1. Purpose

This document explains how Spring's `@Async` method execution works, including its internal interception mechanism, proxy behavior, executor selection, thread-pool scheduling, result and exception handling, transaction boundaries, context propagation, and practical application to the Book Summarizer ingestion pipeline.

> **Core idea:** `@Async` is not an annotation that directly creates a new thread. In Spring's usual proxy-based configuration, it enables interception of method calls and submits the intercepted invocation to an executor.

Implementation details can vary slightly by Spring Framework and Spring Boot version. The descriptions below explain the conventional proxy-based Spring async infrastructure.

## 2. Why asynchronous execution is useful

A synchronous upload request that performs all ingestion work may occupy its HTTP request thread for a long time:

```mermaid
flowchart TD
    A[Client uploads PDF] --> B[HTTP request thread]
    B --> C[Validate PDF]
    C --> D[Store PDF]
    D --> E[Persist book and job]
    E --> F[Extract text]
    F --> G[Detect chapters and passages]
    G --> H[Create chunks]
    H --> I[Generate embeddings]
    I --> J[Persist vectors]
    J --> K[Return HTTP response]
```

This can increase response latency, expose the request to timeout risks, and reduce the capacity available for handling other requests.

With asynchronous execution, the request accepts and records the work, submits it, and returns. Processing continues on a worker thread:

```mermaid
flowchart TD
    A[Client uploads PDF] --> B[HTTP request thread]
    B --> C[Validate and store PDF]
    C --> D[Persist Book and IngestionJob]
    D --> E[Submit background task]
    E --> F[Return HTTP 202 Accepted]

    E --> G[Async executor]
    G --> H[Worker thread]
    H --> I[Extract PDF]
    I --> J[Detect structure]
    J --> K[Chunk content]
    K --> L[Generate embeddings]
    L --> M[Persist PostgreSQL and pgvector]
    M --> N[Update ingestion status]
```

The HTTP response means the job was accepted and persisted; it does not mean ingestion has finished. Clients should query job status or use a notification mechanism.

## 3. Basic example

```java
@Service
public class NotificationService {

    @Async
    public void sendNotification() {
        System.out.println(Thread.currentThread().getName());
        // Potentially expensive work
    }
}
```

Enable async processing:

```java
@Configuration
@EnableAsync
public class AsyncConfiguration {
}
```

Invoke it from another Spring bean:

```java
@Service
@RequiredArgsConstructor
public class OrderService {

    private final NotificationService notificationService;

    public void createOrder() {
        // Synchronous business operation
        notificationService.sendNotification();
        // Caller can continue without waiting for method body completion
    }
}
```

The caller does not create a thread. Spring's proxy/interceptor submits the invocation to an executor.

## 4. Internal Spring architecture

The main conceptual components are:

- `@EnableAsync`: activates annotation-driven async infrastructure.
- `AsyncAnnotationBeanPostProcessor`: contributes async advice to eligible Spring beans.
- Async advisor/interceptor: identifies annotated invocations and intercepts them.
- `AsyncExecutionInterceptor`: adapts the invocation into a task and arranges executor submission.
- `AsyncTaskExecutor` / `Executor`: executes submitted work.
- Target bean: contains the actual business method body.

```mermaid
flowchart TD
    A["@EnableAsync"] --> B[Async annotation infrastructure]
    B --> C[AsyncAnnotationBeanPostProcessor]
    C --> D[Advisor and interceptor]
    D --> E[Spring AOP proxy]
    E --> F[AsyncExecutionInterceptor]
    F --> G[Resolve executor]
    G --> H[Submit task]
    H --> I[Executor worker thread]
    I --> J[Invoke actual target method]
```

Exact bean registrations and internal details can differ by framework version and configuration. The conceptual interception and executor handoff are the important pieces.

## 5. Stage 1: `@EnableAsync`

```java
@Configuration
@EnableAsync
public class AsyncConfiguration {
}
```

`@EnableAsync` imports/enables infrastructure that supports annotation-driven asynchronous method execution.

It enables Spring to:

- Detect methods annotated with `@Async`.
- Build advice/interception for those methods.
- Resolve an executor for an intercepted invocation.
- Adapt invocation completion to supported asynchronous return types.

The annotation does not itself launch threads or alter source code.

## 6. Stage 2: bean post-processing and discovery

During Spring application context initialization, Spring creates and initializes managed beans. Async annotation processing examines eligible beans and adds an async advisor.

Example:

```java
@Component
public class IngestionWorker {

    @Async("bookIngestionExecutor")
    public void processAsync(UUID jobId) {
        // Background work
    }
}
```

Conceptually, the exposed bean becomes:

```text
Spring bean reference
      |
      v
Proxy
  +-- async advisor
  +-- AsyncExecutionInterceptor
      |
      v
Actual IngestionWorker target
```

The actual method remains an ordinary Java method. The proxy supplies asynchronous behavior around calls that pass through it.

## 7. Stage 3: proxy mechanism and invocation

Spring commonly uses JDK dynamic proxies for interface-based proxying or subclass-based (CGLIB) proxies where appropriate. Proxy choice depends on configuration and bean structure.

When another bean calls:

```java
ingestionWorker.processAsync(jobId);
```

the call reaches the proxy first. The proxy does not immediately run the target method body on the caller's thread. The async interceptor handles the invocation and submits it to an executor.

```mermaid
sequenceDiagram
    participant Caller
    participant Proxy as Spring proxy
    participant Interceptor as Async interceptor
    participant Executor
    participant Target as Target bean

    Caller->>Proxy: processAsync(jobId)
    Proxy->>Interceptor: Intercept method
    Interceptor->>Executor: Submit invocation task
    Executor-->>Interceptor: Accepted / result handle
    Interceptor-->>Caller: Return control or async handle
    Executor->>Target: Execute method body
    Target-->>Executor: Complete or throw
```

Spring does not rewrite the original source method. It uses AOP infrastructure to intercept the invocation.

## 8. Stage 4: `AsyncExecutionInterceptor`

The interceptor adapts a method invocation into an asynchronous task. Conceptually it:

1. Examines the intercepted method and its async configuration.
2. Resolves the executor.
3. Captures the invocation and arguments in a task/callable.
4. Submits that task to the executor.
5. Returns an appropriate value or asynchronous result handle.

Illustrative pseudocode—not literal Spring source:

```java
Object invoke(MethodInvocation invocation) {
    Executor executor = determineExecutor(invocation);

    Callable<Object> task = () -> {
        try {
            return invocation.proceed();
        } catch (Throwable ex) {
            throw new ExecutionException(ex);
        }
    };

    return submitTask(executor, task);
}
```

The essential operation is `invocation.proceed()`, which invokes the actual target method as part of the submitted task.

## 9. Stage 5: executor resolution

An executor can be selected by qualifying the method:

```java
@Async("bookIngestionExecutor")
public void processAsync(UUID jobId) {
}
```

Spring's async infrastructure can resolve executors using an explicit qualifier, configured async executor mechanisms such as `AsyncConfigurer`, suitable executor beans, and framework fallback behavior. The exact resolution path depends on the framework version and application configuration.

Do not assume all Spring Boot applications use the same default executor. For predictable production behavior, define and name a dedicated executor.

## 10. Stage 6: thread-pool submission and scheduling

A `ThreadPoolTaskExecutor` wraps Java executor facilities and integrates them with Spring's lifecycle and task-execution abstractions.

Example:

```java
@Configuration
@EnableAsync
public class AsyncConfiguration {

    @Bean(name = "bookIngestionExecutor")
    public ThreadPoolTaskExecutor bookIngestionExecutor() {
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

These are illustrative tuning values, not universal recommendations.

### Typical scheduling behavior

For a `ThreadPoolExecutor`-style configuration, simplified scheduling is:

```mermaid
flowchart TD
    A[Task submitted] --> B{Core worker capacity?}
    B -- Worker needed --> C[Create core worker]
    C --> G[Execute task]
    B -- Otherwise --> D{Queue has capacity?}
    D -- Yes --> E[Enqueue task]
    E --> H[Wait for worker]
    H --> G
    D -- No --> F{Pool below maximum?}
    F -- Yes --> I[Create additional worker]
    I --> G
    F -- No --> J[Reject task]
```

The precise queue/pool behavior is governed by the executor implementation and settings.

### Example

With core pool size 2, max pool size 4, and queue capacity 100:

- Two tasks may occupy baseline workers.
- Further tasks can queue.
- Pool growth can occur when queueing is no longer possible and the pool is below its maximum.
- If workers and queue are saturated, task submission can be rejected.

A bounded queue avoids unlimited task accumulation. Configure rejection behavior and recovery deliberately.

## 11. Stage 7: worker thread runs the target method

```java
@Async("bookIngestionExecutor")
public void processAsync(UUID jobId) {
    log.info("Thread: {}", Thread.currentThread().getName());
    // Actual work
}
```

The executor worker eventually runs the submitted task and invokes the target method.

Typical thread names might look like:

```text
http-nio-8080-exec-3
book-ingestion-1
```

The request thread submits work; the executor worker performs the method body. Pool threads are reused across tasks. Spring does not necessarily create a new OS thread for every invocation.

## 12. Complete execution sequence

```mermaid
sequenceDiagram
    actor Caller
    participant Proxy as Spring Async Proxy
    participant Interceptor as AsyncExecutionInterceptor
    participant Executor as ThreadPoolTaskExecutor
    participant Queue as Task Queue
    participant Worker as Worker Thread
    participant Target as Actual Target Bean

    Caller->>Proxy: processAsync(jobId)
    Proxy->>Interceptor: Intercept invocation
    Interceptor->>Interceptor: Resolve executor
    Interceptor->>Interceptor: Wrap invocation as task
    Interceptor->>Executor: Submit task

    alt Worker available
        Executor->>Worker: Assign task
    else Workers busy and queue available
        Executor->>Queue: Enqueue task
        Note over Queue: Task waits
        Worker->>Queue: Dequeue when available
    else Executor saturated
        Executor-->>Interceptor: Rejection
        Interceptor-->>Caller: Submission failure
    end

    Interceptor-->>Caller: Return async result/control
    Note over Caller: Caller proceeds independently

    Worker->>Target: Execute method body
    Target-->>Worker: Complete or throw

    alt Future-based return
        Worker-->>Executor: Complete result
        Executor-->>Caller: Future completion / exception
    else void return
        Worker-->>Executor: Completion / exception
        Note over Executor: Uncaught async exception handler
    end
```

This diagram is conceptual; exact result adaptation depends on method return type and framework version.

## 13. Return types

Spring supports `void`, `Future<T>`, and `CompletableFuture<T>` for async methods.

### 13.1 `void`

```java
@Async
public void processBook(UUID bookId) {
    performProcessing();
}
```

The caller has no result handle and cannot wait for completion through a returned future.

Uncaught exceptions from `void` async methods are handled through `AsyncUncaughtExceptionHandler`, rather than propagated to the original caller as a normal synchronous exception.

### 13.2 `Future<T>`

```java
@Async
public Future<String> processBook(UUID bookId) {
    String result = performProcessing();
    return CompletableFuture.completedFuture(result);
}
```

Caller:

```java
Future<String> future = service.processBook(bookId);
String result = future.get(); // blocks if not completed
```

### 13.3 `CompletableFuture<T>`

```java
@Async
public CompletableFuture<String> processBook(UUID bookId) {
    String result = performProcessing();
    return CompletableFuture.completedFuture(result);
}
```

Caller:

```java
CompletableFuture<String> future = service.processBook(bookId);

future.thenAccept(result -> log.info("Result: {}", result));
```

`CompletableFuture` allows composition without immediately blocking.

**For ingestion:** `void` is reasonable when persisted `IngestionJob` records are the authoritative job status. Futures are useful for in-process composition but are not durable job records.

## 14. Exception handling

An exception in an async method occurs after the original caller has normally returned. It therefore does not propagate like an ordinary synchronous exception.

### 14.1 `void` method exception handler

```java
@Configuration
@EnableAsync
public class AsyncConfiguration implements AsyncConfigurer {

    @Override
    public AsyncUncaughtExceptionHandler
            getAsyncUncaughtExceptionHandler() {

        return new AsyncUncaughtExceptionHandler() {
            @Override
            public void handleUncaughtException(
                    Throwable ex,
                    Method method,
                    Object... params) {
                // Log, alert, correlate
            }
        };
    }
}
```

This is for uncaught exceptions from async `void` methods. It does not replace application-level failure persistence.

### 14.2 Future-based methods

Exceptions can be captured in the asynchronous result and observed with `get()`, completion stages, or exceptional handlers.

```java
future.exceptionally(ex -> {
    log.error("Async task failed", ex);
    return fallbackValue;
});
```

### 14.3 Persist job failure

For ingestion, explicitly transition the persisted job to `FAILED`:

```java
@Async("bookIngestionExecutor")
public void processAsync(UUID jobId) {
    try {
        stateService.markProcessing(jobId);
        ingestionPipeline.process(jobId);
        stateService.markCompleted(jobId);
    } catch (Exception ex) {
        log.error("Ingestion failed for {}", jobId, ex);
        stateService.markFailed(jobId, safeErrorMessage(ex));
    }
}
```

Treat this as a business lifecycle transition, not just a thread-level exception.

## 15. Self-invocation: a critical proxy limitation

This does not work asynchronously under the default proxy-based arrangement:

```java
@Service
public class BookService {

    public void uploadBook() {
        processAsync();
    }

    @Async
    public void processAsync() {
        // Work
    }
}
```

`uploadBook()` invokes `processAsync()` through `this`, directly on the same object. The call bypasses the Spring proxy and async interceptor.

```mermaid
flowchart TD
    A[External caller] --> B[Spring proxy]
    B --> C[BookService.uploadBook]
    C --> D[this.processAsync]
    D --> E[Target method runs directly]
    E --> F[No async interception]
```

### Correct: separate beans

```java
@Service
@RequiredArgsConstructor
public class BookService {
    private final IngestionWorker worker;

    public void uploadBook(UUID jobId) {
        worker.processAsync(jobId);
    }
}
```

```java
@Component
public class IngestionWorker {

    @Async("bookIngestionExecutor")
    public void processAsync(UUID jobId) {
        // Background processing
    }
}
```

The invocation crosses a Spring bean boundary and reaches the async proxy.

### Additional proxy caveats

- Calls must pass through the proxy.
- Private methods are not suitable proxy interception targets.
- Final methods cannot be overridden by subclass proxies.
- Final classes cannot be subclass-proxied.
- Interface-based proxies expose interface methods.
- The bean must be Spring-managed.

AspectJ-based interception is another option, but the conventional Spring Boot approach is proxy-based.

## 16. Transaction behavior and thread boundaries

`@Async` does not automatically propagate the caller's transaction.

```java
@Transactional
public void uploadBook() {
    bookRepository.save(book);
    worker.processAsync(book.getId());
}
```

The transaction is generally bound to the upload thread. The async invocation runs on another thread and does not inherit the transaction context.

```mermaid
sequenceDiagram
    participant A as Thread A: HTTP
    participant DB as Database
    participant B as Thread B: Async worker

    A->>DB: Begin transaction
    A->>DB: Save Book
    A->>B: Submit async invocation
    A->>DB: Commit transaction
    A-->>A: Return HTTP response

    B->>DB: Start independent database work
    Note over B: No automatic propagation of Thread A transaction
    B->>DB: Read/update persisted records
```

If the worker needs transactional operations, establish transactions in Spring-managed services that the worker calls through their proxies.

Example:

```java
@Service
public class IngestionJobStateService {

    @Transactional
    public void markProcessing(UUID jobId) {
        // Update job state transactionally
    }
}
```

Using a separate state service also avoids transactional self-invocation pitfalls.

## 17. `afterCommit()` and async dispatch

The Book Summarizer design registers an after-commit callback:

```java
TransactionSynchronizationManager.registerSynchronization(
    new TransactionSynchronization() {
        @Override
        public void afterCommit() {
            ingestionWorker.processAsync(jobId);
        }
    }
);
```

This ensures the async worker is not dispatched before the upload transaction successfully commits.

```mermaid
flowchart TD
    A[Upload request] --> B[Persist Book]
    B --> C[Persist IngestionJob]
    C --> D[Register afterCommit callback]
    D --> E{Transaction commits?}
    E -- Rollback --> F[Callback does not run]
    E -- Commit --> G[afterCommit callback]
    G --> H[Invoke worker proxy]
    H --> I[Async interceptor]
    I --> J[Submit executor task]
    J --> K[Worker processes job]
```

This prevents the race where the worker attempts to read an uncommitted job.

However, `afterCommit()` plus `@Async` is **not durable dispatch**. A process crash after database commit but before task submission can leave a persisted queued job that was never sent to the executor. Use recovery scanning or a transactional outbox and durable broker for stronger delivery guarantees.

## 18. Thread-local context propagation

The async worker runs on a different thread. Context does not automatically transfer in general.

Examples include:

- MDC logging fields
- Security context
- Request attributes
- Custom `ThreadLocal` state
- Transaction context

Example MDC task decorator:

```java
executor.setTaskDecorator(task -> {
    Map<String, String> contextMap = MDC.getCopyOfContextMap();

    return () -> {
        try {
            if (contextMap != null) {
                MDC.setContextMap(contextMap);
            }
            task.run();
        } finally {
            MDC.clear();
        }
    };
});
```

This is a simplified MDC example. A production decorator should restore prior thread state correctly and propagate only required context.

Spring Security provides concurrency support for security-context propagation. Do not blindly copy all thread-local state.

## 19. Thread pool configuration and lifecycle

```java
@Configuration
@EnableAsync
public class AsyncConfiguration {

    @Bean("bookIngestionExecutor")
    public ThreadPoolTaskExecutor bookIngestionExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("book-ingestion-");

        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);

        executor.initialize();
        return executor;
    }
}
```

| Setting | Meaning |
|---|---|
| `corePoolSize` | Baseline worker count |
| `maxPoolSize` | Maximum worker count |
| `queueCapacity` | Waiting task capacity |
| `keepAliveSeconds` | Idle timeout for excess workers |
| `threadNamePrefix` | Diagnostic thread naming |
| `waitForTasksToCompleteOnShutdown` | Allow submitted tasks to finish during orderly shutdown |
| `awaitTerminationSeconds` | Shutdown wait duration |

### Rejection policies

When the executor is saturated, task submission may fail. Possible policies include:

- Throw rejection exception.
- Run task on caller thread.
- Discard task.
- Discard an older queued task.

For ingestion, silent loss is usually unacceptable. Define explicit rejection handling and a durable recovery mechanism. Note that a job can already be committed in PostgreSQL when in-memory task submission fails.

## 20. `@Async` compared with manual thread creation

| Mechanism | Characteristics |
|---|---|
| `new Thread()` | Manual thread creation and lifecycle; no built-in bounded pool |
| `ExecutorService` | Java execution abstraction; application manages executor lifecycle |
| `ThreadPoolTaskExecutor` | Spring-managed executor, configurable pool and queue, lifecycle integration |
| `@Async` | Declarative method-level async invocation using Spring interception and an executor |

Avoid creating threads directly inside business services:

```java
new Thread(() -> processBook()).start();
```

A managed executor provides pooling, bounded concurrency, lifecycle integration, and clearer operational control.

## 21. What `@Async` does not guarantee

`@Async` alone does not guarantee:

- Durable task persistence.
- Automatic retry.
- Exactly-once execution.
- Cross-instance coordination.
- Execution after application restart.
- Transaction propagation.
- Job-state persistence.
- Dead-letter handling.
- Execution when submission is rejected.
- Immediate execution.

It provides asynchronous method execution via an executor. Reliability requires additional architecture.

For robust workloads, consider:

- Persistent job state.
- Idempotent pipeline operations.
- Retry and recovery policy.
- Job claiming or locking.
- Executor metrics and observability.
- Transactional outbox and durable broker when needed.

## 22. Complete Book Summarizer ingestion flow

```mermaid
flowchart TD
    A[Client uploads PDF] --> B[BookController]
    B --> C[BookUploadService]
    C --> D[Validate and store PDF]
    C --> E[Persist Book and IngestionJob]
    E --> F[Register afterCommit callback]
    F --> G{Transaction committed?}
    G -- No --> H[No async dispatch]
    G -- Yes --> I[Callback invokes IngestionWorker proxy]
    I --> J[AsyncExecutionInterceptor]
    J --> K[bookIngestionExecutor]
    K --> L{Task accepted?}
    L -- No --> M[Rejection handling / recovery]
    L -- Yes --> N[Worker thread executes]
    N --> O[Mark job PROCESSING]
    O --> P[BookIngestionPipeline]
    P --> Q[Extract PDF text]
    Q --> R[Detect chapters and passages]
    R --> S[Create retrieval chunks]
    S --> T[Generate embeddings]
    T --> U[Persist PostgreSQL and pgvector]
    U --> V[Mark job COMPLETED]
    P --> W{Exception?}
    W -- Yes --> X[Mark job FAILED]
```

### Component responsibilities

| Component | Responsibility |
|---|---|
| `BookUploadService` | Validate, store, and persist book/job |
| `IngestionDispatcher` | Register dispatch after successful commit |
| Async proxy/interceptor | Intercept method and submit invocation |
| `ThreadPoolTaskExecutor` | Manage threads and queued tasks |
| `IngestionWorker` | Orchestrate one job's lifecycle |
| `BookIngestionPipeline` | PDF processing, structure, chunking, embeddings |
| `IngestionJobStateService` | Transactional job/book state transitions |
| PostgreSQL | Durable metadata and job records |
| pgvector | Embedding persistence and similarity retrieval |

## 23. Asynchronous does not mean parallel

Calling:

```java
worker.processAsync(job1);
worker.processAsync(job2);
worker.processAsync(job3);
```

submits three asynchronous invocations. They may execute concurrently, sequentially, or wait in the queue depending on executor capacity and task duration.

Concurrency depends on:

- Worker availability.
- Pool sizing.
- Queue capacity.
- Task duration.
- Rejection behavior.

For PDF parsing and embeddings, tune concurrency based on CPU, memory, database throughput, and embedding-provider limits.

## 24. Debugging and observability

Log thread names and job identifiers:

```java
log.info("Upload thread: {}", Thread.currentThread().getName());
```

```java
log.info("Worker thread: {}", Thread.currentThread().getName());
```

Expected names could be:

```text
http-nio-8080-exec-2
book-ingestion-1
```

Monitor:

- Active executor threads.
- Current pool size.
- Queue depth.
- Rejected task count.
- Ingestion duration.
- Job failure and retry counts.
- Processing backlog.

Micrometer and Spring Boot Actuator can expose executor metrics. Correlate logs using `ingestionJobId`.

## 25. Design recommendations

For the initial single-instance application:

- Keep the worker in a separate Spring bean.
- Use a dedicated bounded executor.
- Use `afterCommit()` to avoid pre-commit dispatch.
- Persist job state and failure details.
- Make ingestion idempotent.
- Implement recovery for stuck `QUEUED` jobs.
- Handle executor rejection explicitly.
- Configure graceful shutdown and observe executor metrics.

For multi-instance or production-grade durable processing, evolve to:

**Transactional outbox → durable broker → idempotent worker → persisted job state/retries.**

An in-memory executor queue is not a substitute for a durable message queue.

## 26. Quick mental model

```text
Normal call:
Caller -> Target method -> Return

Spring @Async call:
Caller
  -> Spring proxy
  -> Async interceptor
  -> Executor submission
  -> Caller returns / receives async handle
  -> Worker thread
  -> Target method executes
  -> Result or exception completes asynchronously
```

The annotation marks intent; Spring's proxy/interceptor and executor provide the runtime behavior.

## 27. Glossary

| Term | Meaning |
|---|---|
| `@Async` | Marks a method invocation for asynchronous execution when intercepted |
| `@EnableAsync` | Enables annotation-driven async infrastructure |
| Proxy | Spring-managed wrapper intercepting eligible method calls |
| Advisor | Defines which method invocations receive advice |
| Interceptor | Implements behavior around the intercepted invocation |
| Executor | Accepts tasks for execution |
| Thread pool | Reuses a managed set of worker threads |
| Queue | Holds tasks waiting for worker capacity |
| `TaskDecorator` | Wraps tasks, often to propagate selected context |
| `afterCommit()` | Transaction callback invoked after successful commit |
| Self-invocation | Same-instance call bypassing proxy-based interception |
| Transactional outbox | Durable database-backed record of events/tasks to publish |

## 28. Summary

Spring `@Async` is declarative asynchronous execution built around method interception and task submission.

The core path is:

1. `@EnableAsync` enables async infrastructure.
2. Spring post-processing adds an advisor to eligible beans.
3. A proxy intercepts an external call to an annotated method.
4. The interceptor resolves an executor and submits a task.
5. A worker thread invokes the actual target method.
6. Completion and exceptions are adapted according to the return type.
7. Business workflows must independently handle durable state, retries, idempotency, and recovery.

For the Book Summarizer, use `@Async` to separate ingestion execution from the upload request, while PostgreSQL job records—not the executor queue—remain the authoritative record of ingestion progress and outcome.
