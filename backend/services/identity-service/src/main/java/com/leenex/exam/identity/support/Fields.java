package com.leenex.exam.identity.support;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.List;
import java.util.Map;

/** A 400 that names the field, so the page can show the message beside it. */
public final class Fields {

    private Fields() {
    }

    public static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, message,
                Map.of("errors", List.of(Map.of("field", field, "message", message))));
    }

    public static String trimmed(String value) {
        return value == null ? "" : value.strip();
    }
}
