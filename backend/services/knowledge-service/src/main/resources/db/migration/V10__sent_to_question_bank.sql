-- Sending AI drafts to the question bank (AI extension Phase 9). A sent draft is kept, marked SENT, with the question
-- it became in catalog-service. It can't be sent twice, rejected or changed here afterwards: the question bank owns it.
ALTER TABLE generated_question DROP CONSTRAINT generated_question_status_check;
ALTER TABLE generated_question
    ADD CONSTRAINT generated_question_status_check CHECK (status IN ('DRAFT', 'REJECTED', 'SENT')),
    ADD COLUMN sent_question_id uuid,
    -- catalog's bank: MAIN, or TRIAL (shown as the Free Public bank, ADR-020)
    ADD COLUMN sent_bank        text CHECK (sent_bank IS NULL OR sent_bank IN ('MAIN', 'TRIAL')),
    ADD COLUMN sent_by          uuid,
    ADD COLUMN sent_at          timestamptz,
    ADD CONSTRAINT generated_question_sent CHECK (
        (status = 'SENT') = (sent_question_id IS NOT NULL AND sent_bank IS NOT NULL AND sent_at IS NOT NULL));
