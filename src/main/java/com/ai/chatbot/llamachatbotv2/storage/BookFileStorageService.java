package com.ai.chatbot.llamachatbotv2.storage;

import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;


public interface BookFileStorageService {

    /**
     * Stores the original PDF and returns its storage URI.
     */
    String store(MultipartFile file, String fileHash) throws IOException;
}

