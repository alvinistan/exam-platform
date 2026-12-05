package com.leenex.exam.knowledge.materials;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The ClamAV INSTREAM client, against a small fake clamd. */
class VirusScannerTests {

    @TempDir
    Path dir;

    /** Accepts one connection, reads the streamed file, answers {@code reply}; returns what it received. */
    private static Thread fakeClamd(ServerSocket server, String reply, AtomicReference<String> received) {
        Thread t = new Thread(() -> {
            try (Socket s = server.accept()) {
                DataInputStream in = new DataInputStream(s.getInputStream());
                byte[] command = in.readNBytes(10);
                StringBuilder data = new StringBuilder();
                int n;
                while ((n = in.readInt()) > 0) {
                    data.append(new String(in.readNBytes(n), StandardCharsets.US_ASCII));
                }
                received.set(new String(command, StandardCharsets.US_ASCII) + "|" + data);
                OutputStream out = s.getOutputStream();
                out.write((reply + "\0").getBytes(StandardCharsets.US_ASCII));
                out.flush();
            } catch (IOException ignored) {
                // the test fails on the scanner side
            }
        });
        t.start();
        return t;
    }

    private Path file(String content) throws IOException {
        Path f = dir.resolve("upload.pdf");
        Files.writeString(f, content);
        return f;
    }

    @Test
    void aCleanFileIsStreamedAndPasses() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            AtomicReference<String> received = new AtomicReference<>();
            Thread clamd = fakeClamd(server, "stream: OK", received);
            VirusScanner scanner = new VirusScanner(
                    new VirusScanner.Settings(true, "127.0.0.1", server.getLocalPort(), Duration.ofSeconds(10)));
            assertThat(scanner.scan(file("%PDF-1.4 hello"))).isInstanceOf(VirusScanner.Result.Clean.class);
            clamd.join(5000);
            assertThat(received.get()).isEqualTo("zINSTREAM\0|%PDF-1.4 hello");
        }
    }

    @Test
    void anInfectedFileIsNamed() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            Thread clamd = fakeClamd(server, "stream: Eicar-Test-Signature FOUND", new AtomicReference<>());
            VirusScanner scanner = new VirusScanner(
                    new VirusScanner.Settings(true, "127.0.0.1", server.getLocalPort(), Duration.ofSeconds(10)));
            assertThat(scanner.scan(file("X5O!P%@AP")))
                    .isEqualTo(new VirusScanner.Result.Infected("Eicar-Test-Signature"));
            clamd.join(5000);
        }
    }

    @Test
    void aScannerThatDoesntAnswerIsReportedNotTrusted() throws Exception {
        int closedPort;
        try (ServerSocket s = new ServerSocket(0)) {
            closedPort = s.getLocalPort();
        }
        VirusScanner scanner = new VirusScanner(
                new VirusScanner.Settings(true, "127.0.0.1", closedPort, Duration.ofSeconds(5)));
        assertThat(scanner.scan(file("data"))).isInstanceOf(VirusScanner.Result.Unavailable.class);
    }

    @Test
    void whenTurnedOffEveryFilePassesWithoutAConnection() throws Exception {
        VirusScanner scanner = new VirusScanner(new VirusScanner.Settings(false, "nowhere.invalid", 1, null));
        assertThat(scanner.scan(file("data"))).isInstanceOf(VirusScanner.Result.Clean.class);
    }
}
