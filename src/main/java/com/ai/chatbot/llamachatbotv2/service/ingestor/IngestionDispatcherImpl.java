package com.ai.chatbot.llamachatbotv2.service.ingestor;

import com.ai.chatbot.llamachatbotv2.service.IngestionWorker;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class IngestionDispatcherImpl
        implements IngestionDispatcher {

    private final IngestionWorker ingestionWorker;

    @Override
    public void dispatchAfterCommit(UUID ingestionJobId) {

        if (!TransactionSynchronizationManager
                .isSynchronizationActive()) {
            throw new IllegalStateException(
                    "Dispatch must be called within an active transaction."
            );
        }

        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {

                    @Override
                    public void afterCommit() {
                        ingestionWorker.processAsync(ingestionJobId);
                    }
                }
        );
    }
}

