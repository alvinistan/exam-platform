package com.leenex.exam.knowledge;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * knowledge-service: the AI content layer (ADR-018). Materials, document processing, hybrid RAG, the knowledge graph,
 * AI providers and budgets, and question generation and validation all run here as background jobs, so a slow or
 * failed AI call can never slow down or stop an exam.
 *
 * <p>Scans {@code com.leenex.exam.platform} for the shared error model, correlation IDs and security baseline.
 */
@SpringBootApplication(scanBasePackages = {"com.leenex.exam.knowledge", "com.leenex.exam.platform"})
@ConfigurationPropertiesScan
@EnableScheduling
public class KnowledgeServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(KnowledgeServiceApplication.class, args);
    }
}
