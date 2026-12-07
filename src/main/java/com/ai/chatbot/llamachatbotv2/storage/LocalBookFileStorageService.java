package com.ai.chatbot.llamachatbotv2.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

@Service
public class LocalBookFileStorageService
        implements BookFileStorageService {

    private final Path storageDirectory;

    public LocalBookFileStorageService(
            @Value("${book.storage.directory:./data/books}")
            String storageDirectory
    ) {
        this.storageDirectory = Path.of(storageDirectory)
                .toAbsolutePath()
                .normalize();
    }

    @Override
    public String store(
            MultipartFile file,
            String fileHash
    ) throws IOException {

        Files.createDirectories(storageDirectory);

        Path destination = storageDirectory
                .resolve(fileHash + ".pdf")
                .normalize();

        if (!destination.startsWith(storageDirectory)) {
            throw new IOException("Invalid storage path.");
        }

        try (var inputStream = file.getInputStream()) {
            Files.copy(
                    inputStream,
                    destination,
                    StandardCopyOption.REPLACE_EXISTING
            );
        }

        return destination.toUri().toString();
    }
}

