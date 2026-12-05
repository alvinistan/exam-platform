package com.leenex.exam.content.config;

import com.leenex.exam.platform.security.ApiAuthorizationRules;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;

@Configuration(proxyBeanMethods = false)
public class ContentConfig {

    /**
     * Visitors may see which categories have lessons and their published tree down to the chapters, like the exam
     * catalogue. Reading a lesson's content needs a student sign-in (owner decision D2; later phases).
     */
    @Bean
    ApiAuthorizationRules publicLessonTree() {
        return rules -> rules.requestMatchers(HttpMethod.GET, "/api/lessons/categories", "/api/lessons/categories/*",
                "/api/lessons/chapters/*").permitAll();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
