package com.ai.chatbot.llamachatbotv2.service.ingestor;

import java.util.UUID;

public interface BookIngestionPipeline {

    void process(UUID ingestionJobId);
}

