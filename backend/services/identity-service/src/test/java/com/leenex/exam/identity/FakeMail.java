package com.leenex.exam.identity;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** A mail server that keeps what it is sent. Accepts one user name and password. */
final class FakeMail {

    static final String USER = "mailer@edubito.test";
    static final String PASSWORD = "mail-password-123";

    record Message(String to, String text) {
    }

    private final ServerSocket socket;
    private final BlockingQueue<Message> inbox = new LinkedBlockingQueue<>();

    FakeMail() {
        try {
            socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        Thread.ofVirtual().start(() -> {
            while (!socket.isClosed()) {
                try {
                    Socket s = socket.accept();
                    Thread.ofVirtual().start(() -> talk(s));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    int port() {
        return socket.getLocalPort();
    }

    /** The next message, or null after waiting a moment. */
    Message next() throws InterruptedException {
        return inbox.poll(5, TimeUnit.SECONDS);
    }

    boolean quiet() throws InterruptedException {
        return inbox.poll(700, TimeUnit.MILLISECONDS) == null;
    }

    private void talk(Socket s) {
        try (s; BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = s.getOutputStream()) {
            say(out, "220 test");
            String to = null;
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                String verb = line.split(" ")[0].toUpperCase();
                if (verb.equals("EHLO")) {
                    say(out, "250-test\r\n250 AUTH PLAIN");
                } else if (verb.equals("AUTH")) {
                    String given = line.split(" ").length > 2 ? line.split(" ")[2] : ask(out, in);
                    boolean right = new String(Base64.getDecoder().decode(given), StandardCharsets.UTF_8)
                            .endsWith("\0" + USER + "\0" + PASSWORD);
                    say(out, right ? "235 ok" : "535 wrong user name or password");
                } else if (verb.equals("RCPT")) {
                    to = line.substring(line.indexOf('<') + 1, line.indexOf('>'));
                    say(out, "250 ok");
                } else if (verb.equals("DATA")) {
                    say(out, "354 go");
                    StringBuilder text = new StringBuilder();
                    for (String l = in.readLine(); !".".equals(l); l = in.readLine()) {
                        text.append(l).append('\n');
                    }
                    inbox.add(new Message(to, text.toString()));
                    say(out, "250 kept");
                } else if (verb.equals("QUIT")) {
                    say(out, "221 bye");
                    return;
                } else {
                    say(out, "250 ok");
                }
            }
        } catch (IOException e) {
            // the client went away
        }
    }

    private static String ask(OutputStream out, BufferedReader in) throws IOException {
        say(out, "334 ");
        return in.readLine();
    }

    private static void say(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }
}
