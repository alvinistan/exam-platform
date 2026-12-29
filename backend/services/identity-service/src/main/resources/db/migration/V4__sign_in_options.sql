-- identity-service · sign-in options (ADR-024): Apple, email with a password, and keys saved by an administrator.

-- An account can be reached in more than one way, so no single one is required any more; one of them always is.
ALTER TABLE app_user ALTER COLUMN google_subject DROP NOT NULL;
ALTER TABLE app_user
    ADD COLUMN apple_subject    text UNIQUE,                 -- Apple's "sub"; stable for one Apple developer team
    ADD COLUMN password_hash    text,                        -- bcrypt, only when the person chose a password
    ADD COLUMN password_set_at  timestamptz,
    ADD COLUMN age_confirmed_at timestamptz,                 -- said they are 16 or over when registering by email
    ADD CONSTRAINT app_user_has_a_way_in
        CHECK (google_subject IS NOT NULL OR apple_subject IS NOT NULL OR password_hash IS NOT NULL),
    ADD CONSTRAINT app_user_password_dated CHECK ((password_hash IS NULL) = (password_set_at IS NULL));

ALTER TABLE oauth_login_request
    ADD COLUMN provider text NOT NULL DEFAULT 'GOOGLE' CHECK (provider IN ('GOOGLE', 'APPLE'));

-- A link sent by email: finish registering, or choose a new password. Only a SHA-256 hash of the link's code is kept.
-- No account exists until the link is used, so nobody can hold an address they don't control.
CREATE TABLE email_link (
    token_hash       bytea       PRIMARY KEY,
    kind             text        NOT NULL CHECK (kind IN ('REGISTER', 'PASSWORD')),
    email            citext      NOT NULL,
    user_id          uuid        REFERENCES app_user (id) ON DELETE CASCADE,
    display_name     text        CHECK (length(display_name) BETWEEN 1 AND 120),
    return_to        text        NOT NULL CHECK (return_to LIKE '/%' AND return_to NOT LIKE '//%'),
    age_confirmed_at timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    expires_at       timestamptz NOT NULL,
    CHECK (expires_at > created_at),
    CHECK ((kind = 'PASSWORD') = (user_id IS NOT NULL)),
    CHECK ((kind = 'REGISTER') = (display_name IS NOT NULL))
);
CREATE INDEX email_link_expiry_idx ON email_link (expires_at);
CREATE INDEX email_link_email_idx  ON email_link (email);

-- Counts per email address (hashed), whether or not an account exists, so limits don't reveal who has one.
CREATE TABLE auth_throttle (
    kind            text        NOT NULL CHECK (kind IN ('SIGN_IN', 'EMAIL')),
    key_hash        bytea       NOT NULL,
    attempts        integer     NOT NULL CHECK (attempts > 0),
    window_ends_at  timestamptz NOT NULL,
    PRIMARY KEY (kind, key_hash)
);

-- What an administrator saved in Admin → Sign-in & payment keys. Without a row, Google uses the server's environment.
CREATE TABLE sign_in_setting (
    provider          text        PRIMARY KEY CHECK (provider IN ('GOOGLE', 'APPLE', 'EMAIL')),
    enabled           boolean     NOT NULL,
    details           jsonb       NOT NULL,                  -- nothing secret
    secret_ciphertext bytea,                                 -- AES-256-GCM; the key is never in this database
    secret_nonce      bytea       CHECK (octet_length(secret_nonce) = 12),
    secret_hint       text        CHECK (length(secret_hint) <= 4),
    version           integer     NOT NULL DEFAULT 1,
    updated_by        uuid        NOT NULL,
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CHECK ((secret_ciphertext IS NULL) = (secret_nonce IS NULL)),
    CHECK (NOT enabled OR secret_ciphertext IS NOT NULL)
);
