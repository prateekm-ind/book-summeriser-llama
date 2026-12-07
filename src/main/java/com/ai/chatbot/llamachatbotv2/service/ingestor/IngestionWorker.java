package com.ai.chatbot.llamachatbotv2.service.ingestor;

import com.ai.chatbot.llamachatbotv2.entity.Book;
import com.ai.chatbot.llamachatbotv2.entity.IngestionJob;
import com.ai.chatbot.llamachatbotv2.entity.IngestionStatus;
import com.ai.chatbot.llamachatbotv2.repo.BookRepository;
import com.ai.chatbot.llamachatbotv2.repo.IngestionJobRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class IngestionWorker {

    private final IngestionJobRepository ingestionJobRepository;
    private final BookRepository bookRepository;
    private final BookIngestionPipeline ingestionPipeline;

    @Async("bookIngestionExecutor")
    public void processAsync(UUID ingestionJobId) {

        try {
            markProcessing(ingestionJobId);

            ingestionPipeline.process(ingestionJobId);

            markCompleted(ingestionJobId);

        } catch (Exception exception) {
            markFailed(ingestionJobId, exception);
        }
    }

    @Transactional
    protected void markProcessing(UUID jobId) {

        IngestionJob job = getJob(jobId);
        Book book = job.getBook();

        job.setStatus(IngestionStatus.PROCESSING);
        job.setStartedAt(Instant.now());

        book.setIngestionStatus(IngestionStatus.PROCESSING);

        ingestionJobRepository.save(job);
        bookRepository.save(book);
    }

    @Transactional
    protected void markCompleted(UUID jobId) {

        IngestionJob job = getJob(jobId);
        Book book = job.getBook();

        job.setStatus(IngestionStatus.COMPLETED);
        job.setProgress(100);
        job.setCompletedAt(Instant.now());

        book.setIngestionStatus(IngestionStatus.COMPLETED);

        ingestionJobRepository.save(job);
        bookRepository.save(book);
    }

    @Transactional
    protected void markFailed(
            UUID jobId,
            Exception exception
    ) {

        IngestionJob job = getJob(jobId);
        Book book = job.getBook();

        job.setStatus(IngestionStatus.FAILED);
        job.setErrorMessage(exception.getMessage());
        job.setCompletedAt(Instant.now());

        book.setIngestionStatus(IngestionStatus.FAILED);

        ingestionJobRepository.save(job);
        bookRepository.save(book);
    }

    private IngestionJob getJob(UUID jobId) {
        return ingestionJobRepository.findById(jobId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Ingestion job not found: " + jobId
                ));
    }
}
