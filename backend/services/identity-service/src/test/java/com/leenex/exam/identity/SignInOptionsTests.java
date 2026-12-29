package com.leenex.exam.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

/** Apple, email with a password, and the keys an administrator saves (ADR-024). */
class SignInOptionsTests extends IdentityTestSupport {

    private static final Pattern CODE = Pattern.compile("/set-password#([A-Za-z0-9_-]{43})");
    private static final String SETTINGS = "/api/admin/auth/settings";

    private Session admin;

    @BeforeEach
    void startClean() throws Exception {
        jdbc.update("DELETE FROM sign_in_setting");
        jdbc.update("DELETE FROM auth_throttle");
        admin = signInAdmin();
    }

    // --- helpers ---------------------------------------------------------------------------------------------------

    private MockHttpServletResponse send(MockHttpServletRequestBuilder request, Object body) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JsonMapper.builder().build().writeValueAsString(body));
        }
        return mvc.perform(request).andReturn().getResponse();
    }

    private MockHttpServletResponse password(String path, Object body) throws Exception {
        return send(post("/api/auth/password/" + path).header("X-Requested-With", "fetch"), body);
    }

    private MockHttpServletResponse asAdmin(MockHttpServletRequestBuilder request, Object body) throws Exception {
        return send(withBearer(request, admin.accessToken()), body);
    }

    private static Map<String, Object> mail(int version, Map<String, Object> changes) {
        Map<String, Object> m = new HashMap<>(Map.of("version", version, "enabled", true, "host", "127.0.0.1", "port",
                MAIL.port(), "username", FakeMail.USER, "password", FakeMail.PASSWORD, "fromAddress", "hello@edubito.test",
                "fromName", "Edubito"));
        m.putAll(changes);
        return m;
    }

    private static Map<String, Object> apple(int version, Map<String, Object> changes) {
        Map<String, Object> m = new HashMap<>(Map.of("version", version, "enabled", true, "servicesId", FakeApple.SERVICES_ID,
                "teamId", FakeApple.TEAM_ID, "keyId", FakeApple.KEY_ID, "privateKey", APPLE.privateKey(), "check", true));
        m.putAll(changes);
        return m;
    }

    private static Map<String, Object> google(int version, Map<String, Object> changes) {
        Map<String, Object> m = new HashMap<>(Map.of("version", version, "enabled", true, "clientId", FakeGoogle.CLIENT_ID,
                "clientSecret", FakeGoogle.CLIENT_SECRET + "-x", "check", false));
        m.putAll(changes);
        return m;
    }

    private void switchOnMail() throws Exception {
        assertThat(asAdmin(put(SETTINGS + "/email"), mail(0, Map.of())).getStatus()).isEqualTo(200);
    }

    private void switchOnApple() throws Exception {
        MockHttpServletResponse r = asAdmin(put(SETTINGS + "/apple"), apple(0, Map.of()));
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(200);
    }

    private static String code(FakeMail.Message message) {
        assertThat(message).as("a message arrived").isNotNull();
        Matcher m = CODE.matcher(message.text().replace("=\n", ""));
        assertThat(m.find()).as(message.text()).isTrue();
        return m.group(1);
    }

    private String register(String email) throws Exception {
        assertThat(password("register", Map.of("email", email, "displayName", "Nila", "ageConfirmed", true, "returnTo",
                "/exams/x")).getStatus()).isEqualTo(202);
        FakeMail.Message message = MAIL.next();
        assertThat(message.to()).isEqualTo(email);
        return code(message);
    }

    private static String unique(String label) {
        return label + "." + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
    }

    private record AppleStart(String state, String nonce, Map<String, List<String>> params, String cookie) {
    }

    private AppleStart startApple() throws Exception {
        MockHttpServletResponse r = mvc.perform(get("/api/auth/apple/start").param("returnTo", "/learn")).andReturn().getResponse();
        Map<String, List<String>> p = UriComponentsBuilder.fromUri(URI.create(r.getRedirectedUrl())).build(true).getQueryParams();
        return new AppleStart(decode(p.get("state").getFirst()), decode(p.get("nonce").getFirst()), p,
                setCookieHeader(r, "__Host-oauth"));
    }

    private MockHttpServletResponse appleReturns(AppleStart s, FakeApple.Grant grant, String user) throws Exception {
        String code = "a-" + UUID.randomUUID();
        APPLE.willGrant(code, grant);
        MockHttpServletRequestBuilder r = post("/api/auth/apple/callback").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .header("Origin", "https://appleid.apple.com").param("code", code).param("state", s.state())
                .cookie(new Cookie("__Host-oauth", s.state()));
        if (user != null) {
            r.param("user", user);
        }
        return mvc.perform(r).andReturn().getResponse();
    }

    private MockHttpServletResponse me(MockHttpServletResponse signedIn) throws Exception {
        String access = read(refresh(setCookie(signedIn, "__Host-rt")), "$.accessToken");
        return mvc.perform(withBearer(get("/api/users/me"), access)).andReturn().getResponse();
    }

    // --- options ---------------------------------------------------------------------------------------------------

    @Test
    void thePageOffersOnlyWhatWorks() throws Exception {
        MockHttpServletResponse before = mvc.perform(get("/api/auth/options")).andReturn().getResponse();
        assertThat(before.getContentAsString()).isEqualTo("{\"google\":true,\"apple\":false,\"password\":false}");
        assertThat(mvc.perform(get("/api/auth/apple/start")).andReturn().getResponse().getRedirectedUrl())
                .isEqualTo(BASE_URL + "/signin?error=not_configured");
        assertThat(password("login", Map.of("email", "a@example.com", "password", "x")).getStatus()).isEqualTo(503);
        switchOnMail();
        switchOnApple();
        assertThat(mvc.perform(get("/api/auth/options")).andReturn().getResponse().getContentAsString())
                .isEqualTo("{\"google\":true,\"apple\":true,\"password\":true}");
    }

    // --- email with a password -------------------------------------------------------------------------------------

    @Test
    void registeringOpensTheAccountOnlyThroughTheLinkAndOnlyOnce() throws Exception {
        switchOnMail();
        String email = unique("nila");
        String code = register(email);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE email = CAST(? AS citext)", Integer.class, email)).isZero();
        MockHttpServletResponse info = password("check", Map.of("code", code));
        assertThat((String) read(info, "$.purpose")).isEqualTo("REGISTER");
        assertThat((String) read(info, "$.email")).isEqualTo(email);

        // a refused password doesn't use the link up
        MockHttpServletResponse weak = password("set", Map.of("code", code, "password", "password123"));
        assertThat(weak.getStatus()).isEqualTo(400);
        assertThat((String) read(weak, "$.errors[0].field")).isEqualTo("password");
        assertThat(password("set", Map.of("code", code, "password", "short")).getStatus()).isEqualTo(400);

        MockHttpServletResponse done = password("set", Map.of("code", code, "password", "green kettle river"));
        assertThat(done.getStatus()).as(done.getContentAsString()).isEqualTo(200);
        assertThat((String) read(done, "$.returnTo")).isEqualTo("/exams/x");
        assertThat(setCookieHeader(done, "__Host-rt")).contains("HttpOnly").contains("Secure").contains("SameSite=Strict");
        MockHttpServletResponse me = me(done);
        assertThat((String) read(me, "$.displayName")).isEqualTo("Nila");
        assertThat((List<String>) read(me, "$.signInMethods")).containsExactly("PASSWORD");
        assertThat((List<String>) read(me, "$.roles")).containsExactly("STUDENT");
        assertThat(password("set", Map.of("code", code, "password", "another good one")).getStatus()).isEqualTo(404);

        assertThat(password("login", Map.of("email", email.toUpperCase(), "password", "green kettle river")).getStatus()).isEqualTo(200);
        String stored = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE email = CAST(? AS citext)", String.class, email);
        assertThat(stored).startsWith("$2").doesNotContain("kettle");
    }

    @Test
    void registeringNeedsAnEmailANameAndBeingSixteen() throws Exception {
        switchOnMail();
        assertThat((String) read(password("register", Map.of("email", "no", "displayName", "N", "ageConfirmed", true)),
                "$.errors[0].field")).isEqualTo("email");
        assertThat((String) read(password("register", Map.of("email", "a@example.com\r\nBcc: b@example.com", "displayName", "N",
                "ageConfirmed", true)), "$.errors[0].field")).isEqualTo("email");
        assertThat((String) read(password("register", Map.of("email", "a@example.com", "displayName", " ", "ageConfirmed", true)),
                "$.errors[0].field")).isEqualTo("displayName");
        assertThat((String) read(password("register", Map.of("email", "a@example.com", "displayName", "N", "ageConfirmed", false)),
                "$.errors[0].field")).isEqualTo("ageConfirmed");
        assertThat(MAIL.quiet()).isTrue();
    }

    @Test
    void answersNeverSayWhoHasAnAccount() throws Exception {
        switchOnMail();
        String known = unique("known");
        password("set", Map.of("code", register(known), "password", "green kettle river"));
        String unknown = unique("unknown");

        MockHttpServletResponse a = password("login", Map.of("email", known, "password", "wrong password"));
        MockHttpServletResponse b = password("login", Map.of("email", unknown, "password", "wrong password"));
        assertThat(a.getStatus()).isEqualTo(401).isEqualTo(b.getStatus());
        assertThat((String) read(a, "$.detail")).isEqualTo(read(b, "$.detail"));

        assertThat(password("forgot", Map.of("email", unknown)).getStatus()).isEqualTo(202);
        assertThat(MAIL.quiet()).isTrue();
        assertThat(password("register", Map.of("email", known, "displayName", "Other", "ageConfirmed", true)).getStatus()).isEqualTo(202);
        assertThat(MAIL.next().text()).contains("already has an account").doesNotContain("/set-password");
    }

    @Test
    void tooManyWrongPasswordsHaveToWaitEvenWithTheRightOne() throws Exception {
        switchOnMail();
        String email = unique("guess");
        password("set", Map.of("code", register(email), "password", "green kettle river"));
        for (int i = 0; i < 10; i++) {
            assertThat(password("login", Map.of("email", email, "password", "guess number " + i)).getStatus()).isEqualTo(401);
        }
        MockHttpServletResponse stopped = password("login", Map.of("email", email, "password", "green kettle river"));
        assertThat(stopped.getStatus()).isEqualTo(429);
        // a link sent to the address is the way out
        assertThat(password("forgot", Map.of("email", email)).getStatus()).isEqualTo(202);
        password("set", Map.of("code", code(MAIL.next()), "password", "purple window lamp"));
        assertThat(password("login", Map.of("email", email, "password", "purple window lamp")).getStatus()).isEqualTo(200);
    }

    @Test
    void messagesToOneAddressAreLimited() throws Exception {
        switchOnMail();
        String email = unique("flood");
        for (int i = 0; i < 4; i++) {
            register(email);
        }
        assertThat(password("register", Map.of("email", email, "displayName", "N", "ageConfirmed", true)).getStatus()).isEqualTo(429);
        assertThat(MAIL.quiet()).isTrue();
    }

    @Test
    void aNewPasswordEndsEveryOtherSession() throws Exception {
        switchOnMail();
        String email = unique("reset");
        String old = setCookie(password("set", Map.of("code", register(email), "password", "green kettle river")), "__Host-rt");
        password("forgot", Map.of("email", email));
        String first = code(MAIL.next());
        password("forgot", Map.of("email", email));
        String second = code(MAIL.next());
        assertThat(password("set", Map.of("code", second, "password", "purple window lamp")).getStatus()).isEqualTo(200);
        assertThat(refresh(old).getStatus()).isEqualTo(401);
        assertThat(password("login", Map.of("email", email, "password", "green kettle river")).getStatus()).isEqualTo(401);
        assertThat(password("set", Map.of("code", first, "password", "yellow bridge tea")).getStatus()).as("older link").isEqualTo(404);
    }

    @Test
    void anExpiredLinkDoesNothing() throws Exception {
        switchOnMail();
        String code = register(unique("late"));
        jdbc.update("UPDATE email_link SET created_at = now() - interval '2 days', expires_at = now() - interval '1 day'");
        assertThat(password("check", Map.of("code", code)).getStatus()).isEqualTo(404);
        assertThat(password("set", Map.of("code", code, "password", "green kettle river")).getStatus()).isEqualTo(404);
    }

    @Test
    void staffCannotUseAPassword() throws Exception {
        switchOnMail();
        password("forgot", Map.of("email", ADMIN_EMAIL));
        assertThat(MAIL.next().text()).contains("sign in with Google").doesNotContain("/set-password");
        // a student who becomes a reviewer later loses the password as a way in
        String email = unique("promoted");
        password("set", Map.of("code", register(email), "password", "green kettle river"));
        jdbc.update("INSERT INTO user_role (user_id, role) SELECT id, 'REVIEWER' FROM app_user WHERE email = CAST(? AS citext)", email);
        assertThat(password("login", Map.of("email", email, "password", "green kettle river")).getStatus()).isEqualTo(403);
    }

    @Test
    void anotherSiteCannotSignSomeoneIn() throws Exception {
        switchOnMail();
        for (String path : List.of("register", "forgot", "check", "set", "login")) {
            assertThat(send(post("/api/auth/password/" + path), Map.of("email", "a@example.com")).getStatus()).as(path).isEqualTo(403);
            assertThat(mvc.perform(post("/api/auth/password/" + path).header("X-Requested-With", "fetch")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("email", "a@example.com"))
                    .andReturn().getResponse().getStatus()).as(path).isEqualTo(415);
        }
    }

    @Test
    void aSuspendedStudentStaysOut() throws Exception {
        switchOnMail();
        String email = unique("suspended");
        password("set", Map.of("code", register(email), "password", "green kettle river"));
        jdbc.update("UPDATE app_user SET status = 'SUSPENDED' WHERE email = CAST(? AS citext)", email);
        assertThat(password("login", Map.of("email", email, "password", "green kettle river")).getStatus()).isEqualTo(403);
        password("forgot", Map.of("email", email));
        assertThat(MAIL.quiet()).isTrue();
    }

    // --- Apple -------------------------------------------------------------------------------------------------------

    @Test
    void appleOpensAnAccountWithTheNameFromItsForm() throws Exception {
        switchOnApple();
        AppleStart s = startApple();
        assertThat(s.params().get("response_mode")).containsExactly("form_post");
        assertThat(s.params().get("client_id")).containsExactly(FakeApple.SERVICES_ID);
        assertThat(decode(s.params().get("redirect_uri").getFirst())).isEqualTo(BASE_URL + "/api/auth/apple/callback");
        // Apple answers with a form POST from its own site, which only carries SameSite=None cookies
        assertThat(s.cookie()).contains("SameSite=None").contains("Secure").contains("HttpOnly");
        String email = unique("apple");
        MockHttpServletResponse r = appleReturns(s, new FakeApple.Grant("001.a", email, "true", s.nonce(), FakeApple.SERVICES_ID),
                "{\"name\":{\"firstName\":\"Amaya\",\"lastName\":\"Perera\"},\"email\":\"ignored@evil.example\"}");
        assertThat(r.getStatus()).isEqualTo(303);
        assertThat(r.getRedirectedUrl()).isEqualTo(BASE_URL + "/learn");
        MockHttpServletResponse me = me(r);
        assertThat((String) read(me, "$.displayName")).isEqualTo("Amaya Perera");
        assertThat((String) read(me, "$.email")).isEqualTo(email);
        assertThat((List<String>) read(me, "$.signInMethods")).containsExactly("APPLE");

        // later sign-ins carry no name, and find the same account
        AppleStart again = startApple();
        MockHttpServletResponse second = me(appleReturns(again, new FakeApple.Grant("001.a", email, true, again.nonce(),
                FakeApple.SERVICES_ID), null));
        assertThat((String) read(second, "$.id")).isEqualTo(read(me, "$.id"));
        assertThat((String) read(second, "$.displayName")).isEqualTo("Amaya Perera");
    }

    @Test
    void appleAnswersThatDontAddUpAreRefused() throws Exception {
        switchOnApple();
        String email = unique("bad");
        AppleStart s = startApple();
        assertThat(appleReturns(s, new FakeApple.Grant("001.b", email, true, "other", FakeApple.SERVICES_ID), null).getRedirectedUrl())
                .endsWith("error=invalid_token");
        s = startApple();
        assertThat(appleReturns(s, new FakeApple.Grant("001.b", email, true, s.nonce(), "com.other.app"), null).getRedirectedUrl())
                .endsWith("error=invalid_token");
        s = startApple();
        assertThat(appleReturns(s, new FakeApple.Grant("001.b", email, "false", s.nonce(), FakeApple.SERVICES_ID), null).getRedirectedUrl())
                .endsWith("error=email_unverified");
        // a state started for Google can't be finished at Apple
        Started g = start("/");
        assertThat(appleReturns(new AppleStart(g.state(), g.nonce(), Map.of(), ""), new FakeApple.Grant("001.b", email, true,
                g.nonce(), FakeApple.SERVICES_ID), null).getRedirectedUrl()).endsWith("error=expired");
        assertThat(mvc.perform(post("/api/auth/apple/callback").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("error", "user_cancelled_authorize")).andReturn().getResponse().getRedirectedUrl()).endsWith("error=cancelled");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE email = CAST(? AS citext)", Integer.class, email)).isZero();
    }

    @Test
    void theSamePersonKeepsOneAccountWhicheverWayTheySignIn() throws Exception {
        switchOnMail();
        switchOnApple();
        String email = unique("same");
        String id = read(me(password("set", Map.of("code", register(email), "password", "green kettle river"))), "$.id");
        AppleStart s = startApple();
        assertThat((String) read(me(appleReturns(s, new FakeApple.Grant("001.same", email, true, s.nonce(), FakeApple.SERVICES_ID),
                null)), "$.id")).isEqualTo(id);
        Session google = signIn("g-same-" + id, email);
        assertThat(google.userId().toString()).isEqualTo(id);
        assertThat(auditCount("SIGN_IN_METHOD_ADDED", google.userId())).isEqualTo(2);
    }

    @Test
    void staffAccountsAreNeverJoinedByEmailAlone() throws Exception {
        switchOnApple();
        AppleStart s = startApple();
        assertThat(appleReturns(s, new FakeApple.Grant("001.notadmin", ADMIN_EMAIL, true, s.nonce(), FakeApple.SERVICES_ID), null)
                .getRedirectedUrl()).endsWith("error=account_conflict");
    }

    @Test
    void deletingTheAccountRemovesEveryWayIn() throws Exception {
        switchOnMail();
        String email = unique("gone");
        MockHttpServletResponse done = password("set", Map.of("code", register(email), "password", "green kettle river"));
        String access = read(refresh(setCookie(done, "__Host-rt")), "$.accessToken");
        assertThat(mvc.perform(withBearer(delete("/api/users/me"), access)).andReturn().getResponse().getStatus()).isEqualTo(202);
        assertThat(password("login", Map.of("email", email, "password", "green kettle river")).getStatus()).isEqualTo(401);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_user WHERE status = 'DELETED' AND (password_hash IS NOT NULL OR "
                + "apple_subject IS NOT NULL OR age_confirmed_at IS NOT NULL)", Integer.class)).isZero();
    }

    // --- saved keys --------------------------------------------------------------------------------------------------

    @Test
    void savedSecretsAreEncryptedAndNeverShown() throws Exception {
        switchOnMail();
        switchOnApple();
        MockHttpServletResponse view = asAdmin(get(SETTINGS), null);
        String pem = APPLE.privateKey();
        assertThat(view.getContentAsString()).doesNotContain(FakeMail.PASSWORD).doesNotContain("PRIVATE KEY")
                .doesNotContain(pem.substring(40, 60)).contains("\"secretHint\":\"\"");
        assertThat(view.getHeader("Cache-Control")).contains("no-store");
        assertThat((String) read(view, "$.apple.redirectUri")).isEqualTo(BASE_URL + "/api/auth/apple/callback");
        for (byte[] c : jdbc.queryForList("SELECT secret_ciphertext FROM sign_in_setting", byte[].class)) {
            assertThat(new String(c, java.nio.charset.StandardCharsets.ISO_8859_1)).doesNotContain(FakeMail.PASSWORD).doesNotContain("PRIVATE");
        }
        assertThat(jdbc.queryForList("SELECT summary::text FROM audit_event WHERE action = 'SIGN_IN_SETTINGS_SAVED'", String.class))
                .isNotEmpty().allSatisfy(t -> assertThat(t).doesNotContain(FakeMail.PASSWORD).doesNotContain("PRIVATE"));
        // a secret moved to another row doesn't open
        jdbc.update("UPDATE sign_in_setting e SET secret_ciphertext = a.secret_ciphertext, secret_nonce = a.secret_nonce "
                + "FROM sign_in_setting a WHERE e.provider = 'EMAIL' AND a.provider = 'APPLE'");
        assertThat((Boolean) read(asAdmin(get(SETTINGS), null), "$.email.state.secretReadable")).isFalse();
        assertThat(mvc.perform(get("/api/auth/options")).andReturn().getResponse().getContentAsString()).contains("\"password\":false");
    }

    @Test
    void wrongKeysAreRefusedAndAnEmptyBoxKeepsTheSavedSecret() throws Exception {
        MockHttpServletResponse wrong = asAdmin(put(SETTINGS + "/apple"), apple(0, Map.of("keyId", "WRONG12345")));
        assertThat(wrong.getStatus()).isEqualTo(400);
        assertThat((String) read(wrong, "$.errors[0].message")).contains("Apple doesn't accept");
        assertThat((String) read(asAdmin(put(SETTINGS + "/apple"), apple(0, Map.of("privateKey", "x".repeat(200)))),
                "$.errors[0].field")).isEqualTo("privateKey");
        switchOnApple();
        assertThat(asAdmin(put(SETTINGS + "/apple"), apple(1, Map.of("privateKey", ""))).getStatus()).isEqualTo(200);
        assertThat(asAdmin(put(SETTINGS + "/apple"), apple(1, Map.of())).getStatus()).as("stale version").isEqualTo(409);

        assertThat(asAdmin(put(SETTINGS + "/google"), google(0, Map.of("check", true))).getStatus()).isEqualTo(400);
        assertThat(asAdmin(put(SETTINGS + "/google"), google(0, Map.of("check", true, "clientSecret", FakeGoogle.CLIENT_SECRET)))
                .getStatus()).isEqualTo(200);
        signInStudent(); // with the saved keys
    }

    @Test
    void aMovedMailServerNeedsThePasswordAgain() throws Exception {
        switchOnMail();
        for (Map<String, Object> change : List.<Map<String, Object>>of(Map.of("host", "smtp.attacker.example"), Map.of("port", 2525),
                Map.of("username", "other"))) {
            Map<String, Object> m = mail(1, change);
            m.put("password", "");
            assertThat((String) read(asAdmin(put(SETTINGS + "/email"), m), "$.errors[0].field")).isEqualTo("password");
        }
        Map<String, Object> renamed = mail(1, Map.of("fromName", "Edubito Help"));
        renamed.put("password", "");
        assertThat(asAdmin(put(SETTINGS + "/email"), renamed).getStatus()).isEqualTo(200);
        assertThat((String) read(asAdmin(post(SETTINGS + "/email/test"), null), "$.sentTo")).isEqualTo(ADMIN_EMAIL);
        assertThat(MAIL.next().text()).contains("Edubito Help");
    }

    @Test
    void aTestMessageSaysWhyItFailed() throws Exception {
        asAdmin(put(SETTINGS + "/email"), mail(0, Map.of("password", "not the password")));
        MockHttpServletResponse r = asAdmin(post(SETTINGS + "/email/test"), null);
        assertThat(r.getStatus()).isEqualTo(409);
        assertThat((String) read(r, "$.detail")).contains("wrong user name or password").doesNotContain("not the password");
    }

    @Test
    void anAdministratorCannotLockThemselvesOut() throws Exception {
        MockHttpServletResponse off = asAdmin(put(SETTINGS + "/google"), google(0, Map.of("enabled", false)));
        assertThat(off.getStatus()).isEqualTo(409);
        assertThat((String) read(off, "$.detail")).contains("without a way to sign in");
        assertThat(asAdmin(delete(SETTINGS + "/google"), null).getStatus()).as("the server's own keys remain").isEqualTo(200);
    }

    @Test
    void theAppleTeamStaysWhileStudentsUseIt() throws Exception {
        switchOnApple();
        AppleStart s = startApple();
        appleReturns(s, new FakeApple.Grant("001.team", unique("team"), true, s.nonce(), FakeApple.SERVICES_ID), null);
        assertThat((String) read(asAdmin(put(SETTINGS + "/apple"), apple(1, Map.of("teamId", "TEAM999999"))), "$.errors[0].field"))
                .isEqualTo("teamId");
        assertThat(asAdmin(delete(SETTINGS + "/apple"), null).getStatus()).isEqualTo(409);
    }
}
