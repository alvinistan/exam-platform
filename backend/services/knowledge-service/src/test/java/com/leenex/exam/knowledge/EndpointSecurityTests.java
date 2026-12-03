package com.leenex.exam.knowledge;

import com.leenex.exam.platform.security.EndpointSecurityMatrix;
import com.leenex.exam.platform.security.TestTokens;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Every knowledge-service endpoint is protected: the AI content layer has no public endpoints. */
class EndpointSecurityTests extends KnowledgeTestSupport {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    void everyEndpointIsProtected() throws Exception {
        EndpointSecurityMatrix.verify(mvc, mapping, Set.of(), Map.of(), TestTokens.student(UUID.randomUUID()),
                TestTokens.admin(UUID.randomUUID()));
    }
}
