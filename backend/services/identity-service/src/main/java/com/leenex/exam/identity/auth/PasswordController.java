package com.leenex.exam.identity.auth;

import com.leenex.exam.identity.token.RefreshTokens;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Registering and signing in with an email address (ADR-024). Every call needs JSON and {@code X-Requested-With: fetch},
 * which another site can't send, so nobody can be signed in to someone else's account by a page they visit.
 */
@RestController
@RequestMapping(path = "/api/auth/password", consumes = MediaType.APPLICATION_JSON_VALUE)
public class PasswordController {

    private final PasswordService passwords;
    private final RefreshTokens refreshTokens;

    public PasswordController(PasswordService passwords, RefreshTokens refreshTokens) {
        this.passwords = passwords;
        this.refreshTokens = refreshTokens;
    }

    public record Registration(String email, String displayName, Boolean ageConfirmed, String returnTo) {
    }

    public record Address(String email) {
    }

    public record Code(String code) {
    }

    public record NewPassword(String code, String password) {
    }

    public record Login(String email, String password) {
    }

    public record Done(String returnTo) {
    }

    @PostMapping("/register")
    public ResponseEntity<Void> register(@RequestHeader(value = AuthController.CSRF_HEADER, required = false) String from,
                                         @RequestBody Registration in) {
        sameSite(from);
        passwords.register(in.email(), in.displayName(), Boolean.TRUE.equals(in.ageConfirmed()), in.returnTo());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/forgot")
    public ResponseEntity<Void> forgot(@RequestHeader(value = AuthController.CSRF_HEADER, required = false) String from,
                                       @RequestBody Address in) {
        sameSite(from);
        passwords.forgot(in.email());
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/check")
    public ResponseEntity<PasswordService.LinkInfo> check(
            @RequestHeader(value = AuthController.CSRF_HEADER, required = false) String from, @RequestBody Code in) {
        sameSite(from);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(passwords.check(in.code()));
    }

    @PostMapping("/set")
    public ResponseEntity<Done> set(@RequestHeader(value = AuthController.CSRF_HEADER, required = false) String from,
                                    @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                    @RequestBody NewPassword in) {
        sameSite(from);
        PasswordService.SignedIn done = passwords.set(in.code(), in.password(), userAgent);
        return signedIn(done.refreshToken()).body(new Done(done.returnTo()));
    }

    @PostMapping("/login")
    public ResponseEntity<Void> login(@RequestHeader(value = AuthController.CSRF_HEADER, required = false) String from,
                                      @RequestHeader(value = HttpHeaders.USER_AGENT, required = false) String userAgent,
                                      @RequestBody Login in) {
        sameSite(from);
        return signedIn(passwords.signIn(in.email(), in.password(), userAgent)).build();
    }

    private ResponseEntity.BodyBuilder signedIn(RefreshTokens.NewToken token) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, AuthCookies.refresh(token.value(), refreshTokens.ttl()).toString());
    }

    private static void sameSite(String requestedWith) {
        if (!"fetch".equals(requestedWith)) {
            throw new ApiException(ProblemCode.FORBIDDEN, "Missing X-Requested-With: fetch header.");
        }
    }
}
