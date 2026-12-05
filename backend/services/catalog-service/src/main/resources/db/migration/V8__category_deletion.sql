-- Deleting a whole category with everything in it (admin; only exams no student used or bought, none published).
-- Published question versions stay frozen for everything else: only a transaction that set
-- catalog.purging = 'on' (CategoryDeletion, SET LOCAL) may delete them, and it still may not change them.
DO $do$
DECLARE
    bank text;
BEGIN
    FOREACH bank IN ARRAY ARRAY['bank_trial', 'bank_main'] LOOP
        EXECUTE format($ddl$
            CREATE OR REPLACE FUNCTION %1$I.guard_frozen_version() RETURNS trigger LANGUAGE plpgsql AS $g$
            BEGIN
                IF TG_OP = 'DELETE' AND current_setting('catalog.purging', true) = 'on' THEN
                    RETURN OLD;
                END IF;
                IF OLD.frozen_at IS NOT NULL THEN
                    RAISE EXCEPTION 'question version %% is frozen (published) and cannot change', OLD.id;
                END IF;
                RETURN COALESCE(NEW, OLD);
            END $g$;

            CREATE OR REPLACE FUNCTION %1$I.guard_frozen_option() RETURNS trigger LANGUAGE plpgsql AS $g$
            BEGIN
                IF TG_OP = 'DELETE' AND current_setting('catalog.purging', true) = 'on' THEN
                    RETURN OLD;
                END IF;
                IF EXISTS (SELECT 1 FROM %1$I.question_version v
                           WHERE v.id = COALESCE(OLD.version_id, NEW.version_id) AND v.frozen_at IS NOT NULL) THEN
                    RAISE EXCEPTION 'options of a frozen (published) question version cannot change';
                END IF;
                RETURN COALESCE(NEW, OLD);
            END $g$;
        $ddl$, bank);
    END LOOP;
END $do$;
