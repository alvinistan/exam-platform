package com.leenex.exam.knowledge.materials;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Material library settings ({@code knowledge.materials.*}).
 *
 * @param dir         where uploaded files are kept (a Docker volume in the compose setup)
 * @param maxFileSize largest file accepted; whole textbooks can be large
 */
@ConfigurationProperties("knowledge.materials")
public record MaterialProperties(String dir, DataSize maxFileSize) {

    public MaterialProperties {
        if (dir == null || dir.isBlank()) {
            dir = "./data/materials";
        }
        if (maxFileSize == null) {
            maxFileSize = DataSize.ofMegabytes(200);
        }
        if (maxFileSize.toBytes() < 1 || maxFileSize.toMegabytes() > 1024) {
            throw new IllegalArgumentException("knowledge.materials.max-file-size must be between 1 byte and 1 GB");
        }
    }
}
