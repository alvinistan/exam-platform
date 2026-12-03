package com.leenex.exam.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.leenex.exam.platform.security.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/** Boots knowledge-service against PostgreSQL 16 with pgvector and checks the AI-extension foundation (Phase 2). */
class KnowledgeServiceApplicationTests extends KnowledgeTestSupport {

    @Test
    void flywayAppliedTheMigrationAndVectorsWork() {
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success AND version = '1'", Integer.class))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT to_regclass('job') IS NOT NULL", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT extversion FROM pg_extension WHERE extname = 'vector'", String.class))
                .startsWith("0.8");
        assertThat(jdbc.queryForObject("SELECT '[1,2,3]'::vector <-> '[1,2,4]'::vector", Double.class))
                .isEqualTo(1.0);
    }

    @Test
    void livenessAndReadinessAreUp() throws Exception {
        mvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void apiEndpointsAreDeniedByDefault() throws Exception {
        mvc.perform(get("/api/admin/ai/jobs").header("X-Correlation-Id", "test-correlation-1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"))
                .andExpect(jsonPath("$.correlationId").value("test-correlation-1"))
                .andExpect(header().string("X-Correlation-Id", "test-correlation-1"));
    }

    @Test
    void forgedTokenIsRejected() throws Exception {
        String token = TestTokens.admin(UUID.randomUUID());
        mvc.perform(get("/api/admin/ai/jobs")
                        .header("Authorization", "Bearer " + token.substring(0, token.length() - 3) + "abc"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void studentsCannotReachAdminEndpoints() throws Exception {
        mvc.perform(get("/api/admin/ai/jobs").header("Authorization", "Bearer " + TestTokens.student(UUID.randomUUID())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void openApiDocumentIsServed() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openapi").exists());
    }
}
