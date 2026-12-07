package com.ai.chatbot.llamachatbotv2.repo;

import com.ai.chatbot.llamachatbotv2.entity.Book;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BookRepository extends JpaRepository<Book, UUID> {

    Optional<Book> findByFileHash(String fileHash);

    boolean existsByFileHash(String fileHash);
}
