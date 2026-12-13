DO $$
BEGIN
    CREATE OR REPLACE FUNCTION prevent_immutable_audit_log_modification()
    RETURNS TRIGGER AS $func$
    BEGIN
        RAISE EXCEPTION 'immutable_audit_logs is append-only: UPDATE and DELETE operations are strictly prohibited';
    END;
    $func$ LANGUAGE plpgsql;

    IF NOT EXISTS (
        SELECT 1
        FROM pg_trigger
        WHERE tgname = 'trg_immutable_audit_logs_append_only'
          AND tgrelid = 'immutable_audit_logs'::regclass
    ) THEN
        CREATE TRIGGER trg_immutable_audit_logs_append_only
            BEFORE UPDATE OR DELETE ON immutable_audit_logs
            FOR EACH ROW
            EXECUTE FUNCTION prevent_immutable_audit_log_modification();
    END IF;
END
$$;;
