-- subscription-service · PayHere details saved by an administrator (ADR-024). Rows are only ever added: the newest one is
-- in use, and the one before it still checks results of payments that were on their way when it was replaced.
CREATE TABLE payment_setting (
    id                         bigserial   PRIMARY KEY,
    use_environment            boolean     NOT NULL DEFAULT false,   -- back to the server's own settings
    enabled                    boolean     NOT NULL,
    sandbox                    boolean     NOT NULL,
    merchant_id                text        NOT NULL,
    merchant_secret_ciphertext bytea,                                -- AES-256-GCM; the key is never in this database
    merchant_secret_nonce      bytea       CHECK (octet_length(merchant_secret_nonce) = 12),
    merchant_secret_hint       text        CHECK (length(merchant_secret_hint) <= 4),
    app_id                     text        NOT NULL DEFAULT '',
    app_secret_ciphertext      bytea,
    app_secret_nonce           bytea       CHECK (octet_length(app_secret_nonce) = 12),
    app_secret_hint            text        CHECK (length(app_secret_hint) <= 4),
    created_by                 uuid        NOT NULL,
    created_at                 timestamptz NOT NULL DEFAULT now(),
    CHECK (use_environment OR (merchant_id <> '' AND merchant_secret_ciphertext IS NOT NULL)),
    CHECK ((merchant_secret_ciphertext IS NULL) = (merchant_secret_nonce IS NULL)),
    CHECK ((app_secret_ciphertext IS NULL) = (app_secret_nonce IS NULL)),
    CHECK ((app_id = '') = (app_secret_ciphertext IS NULL))
);
