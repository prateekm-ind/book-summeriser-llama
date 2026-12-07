package com.ai.chatbot.llamachatbotv2.service.ingestor;

import java.util.UUID;

public interface IngestionDispatcher {

    void dispatchAfterCommit(UUID ingestionJobId);
}

