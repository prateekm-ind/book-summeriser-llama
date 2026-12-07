package com.ai.chatbot.llamachatbotv2.service;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class IngestionWorker {

    // Inject the actual ingestion pipeline here.

    @Async
    public void processAsync(Object jobId) {
        // Load job, extract PDF text, persist structure,
        // create retrieval chunks, generate embeddings,
        // and update job/book status.
    }
}

