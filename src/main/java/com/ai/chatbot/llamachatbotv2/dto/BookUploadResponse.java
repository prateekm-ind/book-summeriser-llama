package com.ai.chatbot.llamachatbotv2.dto;

import java.util.UUID;

public record BookUploadResponse(
        UUID bookId,
        UUID ingestionJobId,
        String title,
        String author,
        String status
) {}
