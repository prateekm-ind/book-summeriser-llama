package com.ai.chatbot.llamachatbotv2.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "books",
        indexes = {
                @Index(name = "idx_books_file_hash", columnList = "file_hash"),
                @Index(name = "idx_books_ingestion_status",
                        columnList = "ingestion_status")
        }
)
@Getter
@Setter
public class Book {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "title", nullable = false, length = 500)
    private String title;

    @Column(name = "author", length = 500)
    private String author;

    @Column(name = "source_type", nullable = false, length = 30)
    private String sourceType = "PDF";

    @Column(name = "source_uri", nullable = false, length = 2048)
    private String sourceUri;

    @Column(name = "file_hash", nullable = false, length = 64)
    private String fileHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "ingestion_status", nullable = false, length = 30)
    private IngestionStatus ingestionStatus = IngestionStatus.QUEUED;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}