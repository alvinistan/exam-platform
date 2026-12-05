-- Reviewer (AI extension Phase 9): checks AI-written questions before an administrator publishes them. A reviewer
-- can't reach the admin area; only the review screens (/api/review/**).
ALTER TABLE user_role DROP CONSTRAINT user_role_role_check;
ALTER TABLE user_role ADD CONSTRAINT user_role_role_check CHECK (role IN ('STUDENT', 'ADMIN', 'REVIEWER'));
