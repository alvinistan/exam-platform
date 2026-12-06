package com.leenex.exam.content.media;

import java.nio.file.Path;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LessonMediaProperties.class)
public class LessonMediaConfig {

    /** Registers image plugins packaged in the application jar (the WebP reader), which ImageIO may not find alone. */
    public LessonMediaConfig() {
        javax.imageio.ImageIO.scanForPlugins();
    }

    @Bean
    LessonMediaStorage lessonMediaStorage(LessonMediaProperties properties) {
        return new LessonMediaStorage(Path.of(properties.dir()));
    }
}
