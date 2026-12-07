package com.ai.chatbot.llamachatbotv2.repo;

import com.ai.chatbot.llamachatbotv2.entity.IngestionJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface IngestionJobRepository extends JpaRepository<IngestionJob, UUID> {
}
