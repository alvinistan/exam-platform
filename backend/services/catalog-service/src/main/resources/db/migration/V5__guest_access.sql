-- Guest exams (AI extension Phase 10). An administrator can open a published exam to guests: people who have not
-- signed in. Guests only ever get questions from the Free Public bank (bank_trial, ADR-020), read as the
-- catalog_trial_reader role, which cannot see bank_main (ADR-009).
ALTER TABLE catalog.exam ADD COLUMN guest_access boolean NOT NULL DEFAULT false;

-- Tables added after V1 (and the new column) must be readable by the bank reader roles too.
GRANT SELECT ON ALL TABLES IN SCHEMA catalog, bank_trial TO catalog_trial_reader;
GRANT SELECT ON ALL TABLES IN SCHEMA catalog, bank_trial, bank_main TO catalog_main_reader;
-- The trial reader must never read the main bank, whatever was granted before.
REVOKE ALL ON ALL TABLES IN SCHEMA bank_main FROM catalog_trial_reader;
REVOKE USAGE ON SCHEMA bank_main FROM catalog_trial_reader;
