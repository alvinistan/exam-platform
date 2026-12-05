package com.leenex.exam.assessment.config;

import com.leenex.exam.platform.security.ApiAuthorizationRules;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class GuestSecurityConfig {

    /**
     * Guest exams need no sign-in (Phase 10). Every request but starting a visit carries the visit's token, which the
     * controller checks; attempts of another visit answer 404. Only exams opened to guests, Free Public bank only.
     */
    @Bean
    ApiAuthorizationRules guestEndpoints() {
        return rules -> rules.requestMatchers("/api/guest/**").permitAll();
    }
}
