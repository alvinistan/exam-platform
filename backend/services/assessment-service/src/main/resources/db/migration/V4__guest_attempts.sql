-- Guest exams (AI extension Phase 10). A guest is someone who has not signed in. They get a guest session: an
-- opaque random token held by their browser; only its SHA-256 hash is stored. Nothing about the device or address is
-- kept. A session lasts a few hours and allows a few attempts; guests only get exams an administrator opened to them,
-- with Free Public bank questions only.
CREATE TABLE guest_session (
    id            uuid PRIMARY KEY,
    token_hash    bytea       NOT NULL UNIQUE CHECK (length(token_hash) = 32),
    created_at    timestamptz NOT NULL DEFAULT now(),
    expires_at    timestamptz NOT NULL,
    attempts_used integer     NOT NULL DEFAULT 0 CHECK (attempts_used >= 0),
    max_attempts  integer     NOT NULL CHECK (max_attempts >= 0),
    CHECK (expires_at > created_at),
    CHECK (attempts_used <= max_attempts)
);
CREATE INDEX guest_session_created_idx ON guest_session (created_at);

-- Who owns an attempt. For a guest, student_id holds the guest session's id (it is the owner key every attempt query
-- already filters on, so a guest can only ever reach their own attempts), and guest_session_id links the session so
-- removing an old session removes its attempts. Guest attempts never come from the Main bank.
ALTER TABLE attempt
    ADD COLUMN owner_kind text NOT NULL DEFAULT 'STUDENT' CHECK (owner_kind IN ('STUDENT', 'GUEST')),
    ADD COLUMN guest_session_id uuid REFERENCES guest_session (id) ON DELETE CASCADE,
    ADD CONSTRAINT attempt_guest_owner CHECK (
        (owner_kind = 'GUEST') = (guest_session_id IS NOT NULL)
        AND (owner_kind = 'STUDENT' OR (student_id = guest_session_id AND bank = 'TRIAL')));
CREATE INDEX attempt_guest_session_idx ON attempt (guest_session_id) WHERE guest_session_id IS NOT NULL;
