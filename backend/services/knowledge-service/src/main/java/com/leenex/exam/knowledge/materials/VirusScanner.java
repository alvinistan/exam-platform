package com.leenex.exam.knowledge.materials;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Checks uploads with a ClamAV daemon (clamd) over its INSTREAM protocol. Off by default: clamd needs about 1 GB of
 * memory, which the single test server doesn't have to spare. When it's turned on and clamd doesn't answer, uploads
 * are refused (never let through unchecked).
 */
@Component
public class VirusScanner {

    /**
     * @param enabled whether uploads are scanned
     * @param host    clamd host (the {@code clamav} container in the compose setup)
     * @param port    clamd port
     * @param timeout longest wait for clamd
     */
    @ConfigurationProperties("knowledge.virus-scan")
    public record Settings(boolean enabled, String host, int port, Duration timeout) {
        public Settings {
            host = host == null || host.isBlank() ? "clamav" : host;
            port = port <= 0 ? 3310 : port;
            timeout = timeout == null ? Duration.ofSeconds(120) : timeout;
        }
    }

    public sealed interface Result {
        record Clean() implements Result {
        }

        record Infected(String name) implements Result {
        }

        /** The scanner couldn't be reached or gave an answer we don't understand. */
        record Unavailable(String reason) implements Result {
        }
    }

    private static final int CHUNK = 64 * 1024;
    private final Settings settings;

    public VirusScanner(Settings settings) {
        this.settings = settings;
    }

    public boolean enabled() {
        return settings.enabled();
    }

    public Result scan(Path file) {
        if (!settings.enabled()) {
            return new Result.Clean();
        }
        try (Socket socket = new Socket()) {
            int timeout = (int) Math.min(Integer.MAX_VALUE, settings.timeout().toMillis());
            socket.connect(new InetSocketAddress(settings.host(), settings.port()), 10_000);
            socket.setSoTimeout(timeout);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
            byte[] buffer = new byte[CHUNK];
            try (InputStream in = Files.newInputStream(file)) {
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.writeInt(n);
                    out.write(buffer, 0, n);
                }
            }
            out.writeInt(0);
            out.flush();
            String reply = new String(socket.getInputStream().readNBytes(4096), StandardCharsets.US_ASCII)
                    .replace("\0", "").strip();
            if (reply.endsWith("OK") && !reply.contains("FOUND")) {
                return new Result.Clean();
            }
            if (reply.endsWith("FOUND")) {
                String name = reply.replaceFirst("^stream:\\s*", "").replaceFirst("\\s*FOUND$", "");
                return new Result.Infected(name.isBlank() ? "unknown" : name);
            }
            return new Result.Unavailable(reply.isEmpty() ? "no answer" : reply);
        } catch (IOException e) {
            return new Result.Unavailable(e.getClass().getSimpleName());
        }
    }
}
