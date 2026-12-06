-- Run from psql with ON_ERROR_STOP and -v issuer='https://id.example/realms/everthread'.
-- Place the operator-reviewed account-links.csv in the current working directory.
\set ON_ERROR_STOP on
BEGIN;
SELECT set_config('theeverthread.migration_issuer', :'issuer', true);

CREATE TEMP TABLE reviewed_links (
    account_id BIGINT PRIMARY KEY,
    expected_email VARCHAR(254) NOT NULL,
    subject_id VARCHAR(255) UNIQUE NOT NULL CHECK (btrim(subject_id) <> '')
) ON COMMIT DROP;
\copy reviewed_links(account_id, expected_email, subject_id) FROM 'account-links.csv' CSV HEADER

LOCK TABLE account IN SHARE MODE;
LOCK TABLE oidc_identity IN SHARE ROW EXCLUSIVE MODE;
DO $$
DECLARE issuer_url TEXT := current_setting('theeverthread.migration_issuer');
BEGIN
    IF issuer_url !~ '^https://[^/]+/realms/[^/]+$' AND
       issuer_url !~ '^http://(127\.0\.0\.1|localhost)(:[0-9]+)?/realms/[^/]+$' THEN
        RAISE EXCEPTION 'Supply the canonical Keycloak realm issuer';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM reviewed_links) THEN
        RAISE EXCEPTION 'No reviewed account links were supplied';
    END IF;
    IF EXISTS (
        SELECT 1 FROM reviewed_links r LEFT JOIN account a ON a.id = r.account_id
        WHERE a.status IS DISTINCT FROM 'ACTIVE' OR a.email IS DISTINCT FROM r.expected_email
    ) THEN
        RAISE EXCEPTION 'A target account is missing, inactive, or has a changed email';
    END IF;
    IF EXISTS (
        SELECT 1 FROM reviewed_links r JOIN oidc_identity i ON i.issuer = issuer_url
            AND (i.account_id = r.account_id OR i.subject_id = r.subject_id)
        WHERE i.account_id <> r.account_id OR i.subject_id <> r.subject_id
    ) THEN
        RAISE EXCEPTION 'A subject or account is already linked to a different identity';
    END IF;
    INSERT INTO oidc_identity (issuer, subject_id, account_id)
    SELECT issuer_url, subject_id, account_id FROM reviewed_links
    ON CONFLICT (issuer, subject_id) DO NOTHING;
END $$;
COMMIT;
