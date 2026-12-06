package com.leenex.exam.content;

import com.leenex.exam.platform.security.EndpointSecurityMatrix;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** Every content-service endpoint is protected unless listed here as public; admin ones refuse students. */
class EndpointSecurityTests extends ContentTestSupport {

    /** The Learn catalogue is public like the exam catalogue; lesson content will need a sign-in. */
    static final Set<String> PUBLIC = Set.of(
            "GET /api/lessons/categories",
            "GET /api/lessons/categories/{categoryId}",
            "GET /api/lessons/chapters/{nodeId}",
            // lesson media links carry a short-lived signature, which is the permission (ADR-012 design)
            "GET /api/lessons/media/{key:[a-f0-9]{32}\\.(?:png|jpg|pdf)}");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Test
    void everyEndpointIsProtectedUnlessPublic() throws Exception {
        EndpointSecurityMatrix.verify(mvc, mapping, PUBLIC, Map.of(), STUDENT, ADMIN);
    }
}
