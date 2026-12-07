package com.ai.chatbot.llamachatbotv2.service;

import com.ai.chatbot.llamachatbotv2.dto.BookUploadResponse;
import com.ai.chatbot.llamachatbotv2.entity.Book;
import com.ai.chatbot.llamachatbotv2.entity.IngestionJob;
import com.ai.chatbot.llamachatbotv2.entity.IngestionStatus;
import com.ai.chatbot.llamachatbotv2.repo.BookRepository;
import com.ai.chatbot.llamachatbotv2.repo.IngestionJobRepository;
import com.ai.chatbot.llamachatbotv2.storage.BookFileStorageService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class BookUploadService {

    private final BookRepository bookRepository;
    private final IngestionJobRepository ingestionJobRepository;
    private final BookFileStorageService fileStorageService;
    private final IngestionDispatcher ingestionDispatcher;

    private static final long MAX_FILE_SIZE = 50L * 1024 * 1024;

    @Transactional
    public BookUploadResponse uploadBook(
            MultipartFile file,
            String title,
            String author
    ) {

        validatePdf(file);

        String fileHash = calculateSha256(file);

        // Store the uploaded PDF in filesystem/object storage.
        String fileUri = storePdf(file, fileHash);

        // Create the book record.
        Book book = new Book();
        book.setTitle(resolveTitle(title, file));
        book.setAuthor(author);
        book.setSourceType("PDF");
        book.setSourceUri(fileUri);
        book.setFileHash(fileHash);
        book.setIngestionStatus(IngestionStatus.QUEUED);

        book = bookRepository.save(book);

        // Create an ingestion job.
        IngestionJob job = new IngestionJob();
        job.setBook(book);
        job.setJobType("PDF_INGESTION");
        job.setStatus(IngestionStatus.QUEUED);
        job.setProgress(0);

        job = ingestionJobRepository.save(job);

        // Dispatch after transaction commit.
        ingestionDispatcher.dispatchAfterCommit(job.getId());

        return new BookUploadResponse(
                book.getId(),
                job.getId(),
                book.getTitle(),
                book.getAuthor(),
                "QUEUED"
        );
    }

    private void validatePdf(MultipartFile file) {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("PDF file is required.");
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException(
                    "PDF file exceeds the maximum allowed size of 50 MB."
            );
        }

        String originalFilename = file.getOriginalFilename();

        if (originalFilename == null ||
                !originalFilename.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new IllegalArgumentException(
                    "Only PDF files are supported."
            );
        }

        if (file.getContentType() != null &&
                !file.getContentType().equalsIgnoreCase("application/pdf")) {
            throw new IllegalArgumentException(
                    "Uploaded file must have application/pdf content type."
            );
        }

        // Validate actual PDF structure, not just extension.
        try (var inputStream = file.getInputStream();
             var document = org.apache.pdfbox.Loader.loadPDF(
                     file.getBytes()
             )) {

            if (document.getNumberOfPages() == 0) {
                throw new IllegalArgumentException(
                        "The uploaded PDF contains no pages."
                );
            }

        } catch (IOException exception) {
            throw new IllegalArgumentException(
                    "The uploaded file is not a valid readable PDF.",
                    exception
            );
        }
    }

    private String calculateSha256(MultipartFile file) {

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(file.getBytes());

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException | IOException exception) {
            throw new RuntimeException(
                    "Unable to calculate PDF checksum.",
                    exception
            );
        }
    }

    private String storePdf(MultipartFile file, String fileHash) {

        try {
            return fileStorageService.store(file, fileHash);
        } catch (IOException exception) {
            throw new RuntimeException(
                    "Unable to store uploaded PDF.",
                    exception
            );
        }
    }

    private String resolveTitle(String title, MultipartFile file) {

        if (title != null && !title.isBlank()) {
            return title.trim();
        }

        String filename = file.getOriginalFilename();

        if (filename == null) {
            return "Untitled Book";
        }

        return filename.replaceFirst("(?i)\\.pdf$", "");
    }
}
