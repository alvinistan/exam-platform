package com.leenex.exam.subscription.billing;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.subscription.config.SubscriptionProperties.PayHere;
import com.leenex.exam.subscription.finance.RefundGateway;
import com.leenex.exam.subscription.support.AuditLog;
import com.leenex.exam.subscription.support.Requests;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin → Sign-in &amp; payment keys: PayHere (ADR-024). Secrets go in and never come out. */
@RestController
@RequestMapping("/api/admin/billing/payment-settings")
@PreAuthorize("hasRole('ADMIN')")
public class PaymentSettingsController {

    private final PaymentSettings settings;
    private final RefundGateway refunds;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    public PaymentSettingsController(PaymentSettings settings, RefundGateway refunds, AuditLog audit, TransactionTemplate tx) {
        this.settings = settings;
        this.refunds = refunds;
        this.audit = audit;
        this.tx = tx;
    }

    /**
     * @param provider       what students can pay with now: PAYHERE, TEST or NONE
     * @param source         SAVED, ENVIRONMENT or NONE: where the details below come from
     * @param secretReadable false when the encryption key changed and the secrets have to be entered again
     * @param notifyUrl      where PayHere reports results; must be reachable from the internet
     * @param sandboxBlocked why sandbox details can't be used on this server, or null
     */
    public record View(long version, String provider, String source, boolean enabled, boolean sandbox, String merchantId,
                       String merchantSecretHint, String appId, String appSecretHint, boolean secretReadable,
                       OffsetDateTime savedAt, String domain, String notifyUrl, String sandboxBlocked, String liveBlocked,
                       boolean savedIgnored) {
    }

    /** An empty secret keeps the saved one; an empty App ID removes the refund key. */
    public record Input(long version, boolean enabled, boolean sandbox, String merchantId, String merchantSecret,
                        String appId, String appSecret, boolean check) {
    }

    @GetMapping
    public ResponseEntity<View> get() {
        return respond();
    }

    @PutMapping
    public ResponseEntity<View> save(@RequestBody Input in) {
        String merchantId = trimmed(in.merchantId());
        String appId = trimmed(in.appId());
        if (!merchantId.matches("[0-9]{5,12}")) {
            throw Requests.invalid("merchantId", "The Merchant ID is a number of 5 to 12 digits.");
        }
        String blocked = settings.allowed(in.sandbox());
        if (in.enabled() && blocked != null) {
            throw Requests.invalid("sandbox", blocked);
        }
        PaymentSettings.Saved before = settings.latest().filter(s -> !s.useEnvironment()).orElse(null);
        // a merchant secret belongs to one merchant ID, in the sandbox or live
        boolean sameMerchant = before != null && before.payhere().merchantId().equals(merchantId)
                && before.payhere().sandbox() == in.sandbox();
        String secret = secret(in.merchantSecret(), sameMerchant ? before.payhere().merchantSecret() : null, "merchantSecret");
        boolean sameApp = before != null && before.payhere().appId().equals(appId)
                && before.payhere().sandbox() == in.sandbox();
        String appSecret = appId.isEmpty() ? null
                : secret(in.appSecret(), sameApp ? before.payhere().appSecret() : null, "appSecret");
        if (!appId.matches("[A-Za-z0-9_-]{0,100}")) {
            throw Requests.invalid("appId", "Copy the App ID as PayHere shows it.");
        }
        PayHere payhere = new PayHere(merchantId, secret, in.sandbox(), appId, appSecret);
        if (in.check() && !appId.isEmpty()) {
            String problem = refunds.check(payhere);
            if (problem != null) {
                throw Requests.invalid("appSecret", problem);
            }
        }
        boolean saved = Boolean.TRUE.equals(tx.execute(status -> {
            if (!settings.add(in.version(), in.enabled(), payhere, CurrentUser.id())) {
                return false;
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("enabled", in.enabled());
            summary.put("sandbox", in.sandbox());
            summary.put("merchantId", merchantId);
            summary.put("merchantSecretChanged", !trimmed(in.merchantSecret()).isEmpty());
            summary.put("refundKey", !appId.isEmpty());
            audit.record(CurrentUser.id(), "PAYMENT_SETTINGS_SAVED", "PAYMENT_SETTING", "PAYHERE", summary);
            return true;
        }));
        if (!saved) {
            throw Requests.staleVersion();
        }
        return respond();
    }

    /** Back to the server's own settings. */
    @DeleteMapping
    public ResponseEntity<View> remove() {
        tx.executeWithoutResult(status -> {
            settings.useEnvironment(CurrentUser.id());
            audit.record(CurrentUser.id(), "PAYMENT_SETTINGS_REMOVED", "PAYMENT_SETTING", "PAYHERE", Map.of());
        });
        return respond();
    }

    private static String secret(String entered, String saved, String field) {
        String value = trimmed(entered);
        if (value.isEmpty()) {
            if (saved == null) {
                throw Requests.invalid(field, "Enter this to save it.");
            }
            return saved;
        }
        if (value.length() < 8 || value.length() > 300) {
            throw Requests.invalid(field, "This doesn't look complete. Copy it again.");
        }
        return value;
    }

    private static String trimmed(String s) {
        return s == null ? "" : s.strip();
    }

    private ResponseEntity<View> respond() {
        PaymentSettings.Saved s = settings.latest().orElse(null);
        String provider = settings.inUse().provider();
        View view;
        if (s == null || s.useEnvironment()) {
            boolean env = settings.environmentReady();
            PayHere p = settings.environmentPayHere();
            view = new View(s == null ? 0 : s.id(), provider, env ? "ENVIRONMENT" : "NONE", env, !env || p.sandbox(),
                    env ? p.merchantId() : "", null, env && p.appId() != null ? p.appId() : "", null, true, null,
                    settings.domain(), settings.publicUrl("/api/payments/webhooks/payhere"), settings.allowed(true),
                    settings.allowed(false), settings.ignored());
        } else {
            PayHere p = s.payhere();
            view = new View(s.id(), provider, "SAVED", s.enabled(), p.sandbox(), p.merchantId(), s.merchantSecretHint(),
                    p.appId(), s.appSecretHint(), p.merchantSecret() != null && (p.appId().isEmpty() || p.appSecret() != null),
                    s.savedAt(), settings.domain(), settings.publicUrl("/api/payments/webhooks/payhere"),
                    settings.allowed(true), settings.allowed(false), settings.ignored());
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(view);
    }
}
