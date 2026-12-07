package com.ai.chatbot.llamachatbotv2.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
public class IngestionDispatcher {

    private final IngestionWorker ingestionWorker;

    public void dispatchAfterCommit(Object jobId) {

        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {

                    @Override
                    public void afterCommit() {
                        ingestionWorker.processAsync(jobId);
                    }
                }
        );
    }
}

