package com.leenex.exam.identity.settings;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin → Sign-in &amp; payment keys: Google, Apple and the mail server. {@code version} is the one the page was opened with. */
@RestController
@RequestMapping("/api/admin/auth/settings")
@PreAuthorize("hasRole('ADMIN')")
public class AdminSignInSettingsController {

    private final SignInSettingsService service;

    public AdminSignInSettingsController(SignInSettingsService service) {
        this.service = service;
    }

    public record GoogleInput(int version, boolean enabled, String clientId, String clientSecret, boolean check) {
    }

    public record AppleInput(int version, boolean enabled, String servicesId, String teamId, String keyId,
                             String privateKey, boolean check) {
    }

    public record MailInput(int version, boolean enabled, String host, int port, String username, String password,
                            String fromAddress, String fromName) {
    }

    @GetMapping
    public ResponseEntity<SignInSettingsService.View> get() {
        return respond(service.view());
    }

    @PutMapping("/google")
    public ResponseEntity<SignInSettingsService.View> google(@RequestBody GoogleInput in) {
        return respond(service.saveGoogle(CurrentUser.id(), in.version(), in.enabled(), in.clientId(), in.clientSecret(),
                in.check()));
    }

    @PutMapping("/apple")
    public ResponseEntity<SignInSettingsService.View> apple(@RequestBody AppleInput in) {
        return respond(service.saveApple(CurrentUser.id(), in.version(), in.enabled(), in.servicesId(), in.teamId(),
                in.keyId(), in.privateKey(), in.check()));
    }

    @PutMapping("/email")
    public ResponseEntity<SignInSettingsService.View> email(@RequestBody MailInput in) {
        return respond(service.saveMail(CurrentUser.id(), in.version(), in.enabled(), in.host(), in.port(), in.username(),
                in.password(), in.fromAddress(), in.fromName()));
    }

    @PostMapping("/email/test")
    public Map<String, String> testEmail() {
        return Map.of("sentTo", service.testMail(CurrentUser.id()));
    }

    @DeleteMapping("/{provider}")
    public ResponseEntity<SignInSettingsService.View> remove(@PathVariable String provider) {
        SignInSettings.Provider which;
        try {
            which = SignInSettings.Provider.valueOf(provider.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Not found.");
        }
        return respond(service.remove(CurrentUser.id(), which));
    }

    private static ResponseEntity<SignInSettingsService.View> respond(SignInSettingsService.View view) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
