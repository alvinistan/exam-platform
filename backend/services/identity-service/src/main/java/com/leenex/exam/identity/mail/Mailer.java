package com.leenex.exam.identity.mail;

import com.leenex.exam.identity.config.IdentityProperties;
import com.leenex.exam.identity.settings.SignInSettings;
import jakarta.annotation.PreDestroy;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/** Sends plain-text messages through the mail server saved in Admin, always encrypted. Contents are never logged. */
@Component
public class Mailer {

    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    private final boolean allowPrivateHosts;
    private final ExecutorService background = Executors.newVirtualThreadPerTaskExecutor();

    public Mailer(IdentityProperties properties) {
        this.allowPrivateHosts = properties.mail().allowPrivateHosts();
    }

    public static class MailFailure extends Exception {
        MailFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Off the request's thread, so how long an answer takes doesn't tell whether a message was sent. */
    public void sendLater(SignInSettings.Mail server, String to, String subject, String text) {
        background.execute(() -> {
            try {
                send(server, to, subject, text);
            } catch (MailFailure e) {
                log.error("A message couldn't be sent: {}", e.getMessage());
            }
        });
    }

    public void send(SignInSettings.Mail server, String to, String subject, String text) throws MailFailure {
        boolean here = checkHost(server.host());
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(server.host());
        sender.setPort(server.port());
        sender.setDefaultEncoding(StandardCharsets.UTF_8.name());
        Properties p = sender.getJavaMailProperties();
        if (!server.username().isEmpty()) {
            sender.setUsername(server.username());
            sender.setPassword(server.password());
            p.put("mail.smtp.auth", "true");
        }
        if (server.port() == 465) {
            p.put("mail.smtp.ssl.enable", "true");
        } else if (!here) {
            p.put("mail.smtp.starttls.enable", "true");
            p.put("mail.smtp.starttls.required", "true");
        }
        p.put("mail.smtp.ssl.checkserveridentity", "true");
        p.put("mail.smtp.connectiontimeout", "10000");
        p.put("mail.smtp.timeout", "15000");
        p.put("mail.smtp.writetimeout", "15000");
        try {
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper m = new MimeMessageHelper(message, StandardCharsets.UTF_8.name());
            m.setFrom(new InternetAddress(server.fromAddress(), server.fromName(), StandardCharsets.UTF_8.name()));
            m.setTo(to);
            m.setSubject(subject);
            m.setText(text);
            sender.send(message);
        } catch (MailException | MessagingException | UnsupportedEncodingException e) {
            // the server's own words (a wrong password, a refused sender) without our message in them
            Throwable cause = e;
            while (cause.getCause() != null) {
                cause = cause.getCause();
            }
            String reason = String.valueOf(cause.getMessage()).replaceAll("\\s+", " ");
            throw new MailFailure(reason.length() > 200 ? reason.substring(0, 200) : reason, e);
        }
    }

    /**
     * Refuses addresses inside the server's own network, so this setting can't be used to reach other services there.
     * True when the host is one of those and they are allowed (tests and local development).
     */
    private boolean checkHost(String host) throws MailFailure {
        boolean inside = false;
        try {
            for (InetAddress a : InetAddress.getAllByName(host)) {
                byte[] raw = a.getAddress();
                inside |= a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()
                        || a.isMulticastAddress() || raw.length == 16 && (raw[0] & 0xfe) == 0xfc
                        || raw.length == 4 && (raw[0] & 0xff) == 100 && (raw[1] & 0xc0) == 64;
            }
        } catch (UnknownHostException e) {
            throw new MailFailure("The mail server's name can't be found.", e);
        }
        if (inside && !allowPrivateHosts) {
            throw new MailFailure("The mail server's address is inside a private network.", null);
        }
        return inside;
    }

    @PreDestroy
    void stop() {
        background.close();
    }
}
