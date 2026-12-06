--liquibase formatted sql
--changeset betterf:20261205-001-manual-labels
CREATE TABLE KNOWLEDGE_WORKSPACE_LABEL (
    WORKSPACE_ID BIGINT NOT NULL REFERENCES WORKSPACE(ID) ON DELETE CASCADE,
    LABEL_KEY TEXT NOT NULL,
    NAME VARCHAR(60) NOT NULL,
    PRIMARY KEY (WORKSPACE_ID, LABEL_KEY)
);

ALTER TABLE KNOWLEDGE_TICKET
    ADD COLUMN MANUAL_LABELS TEXT NOT NULL DEFAULT '[]',
    ADD COLUMN SUBMISSION_LABELS TEXT NOT NULL DEFAULT '[]';

ALTER TABLE KNOWLEDGE_TICKET DROP COLUMN SEARCH_DOCUMENT;
ALTER TABLE KNOWLEDGE_TICKET ADD COLUMN SEARCH_DOCUMENT tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('pg_catalog.english', coalesce(CONTENT::jsonb->>'title', '')), 'A') ||
    setweight(to_tsvector('pg_catalog.english', coalesce(CONTENT::jsonb->>'capture', '')), 'B') ||
    setweight(jsonb_to_tsvector('pg_catalog.english', MANUAL_LABELS::jsonb, '["string"]'::jsonb), 'B') ||
    setweight(jsonb_to_tsvector('pg_catalog.english',
        jsonb_path_query_array(CONTENT::jsonb, '$.details[*].text'), '["string"]'::jsonb), 'C')
) STORED;
CREATE INDEX KNOWLEDGE_TICKET_SEARCH ON KNOWLEDGE_TICKET USING GIN (SEARCH_DOCUMENT);
CREATE INDEX KNOWLEDGE_TICKET_MANUAL_LABELS ON KNOWLEDGE_TICKET USING GIN ((MANUAL_LABELS::jsonb) jsonb_path_ops);
--rollback DROP INDEX KNOWLEDGE_TICKET_MANUAL_LABELS;
--rollback ALTER TABLE KNOWLEDGE_TICKET DROP COLUMN SEARCH_DOCUMENT;
--rollback ALTER TABLE KNOWLEDGE_TICKET ADD COLUMN SEARCH_DOCUMENT tsvector GENERATED ALWAYS AS (setweight(to_tsvector('pg_catalog.english', coalesce(CONTENT::jsonb->>'title', '')), 'A') || setweight(to_tsvector('pg_catalog.english', coalesce(CONTENT::jsonb->>'capture', '')), 'B') || setweight(jsonb_to_tsvector('pg_catalog.english', jsonb_path_query_array(CONTENT::jsonb, '$.details[*].text'), '["string"]'::jsonb), 'C')) STORED;
--rollback CREATE INDEX KNOWLEDGE_TICKET_SEARCH ON KNOWLEDGE_TICKET USING GIN (SEARCH_DOCUMENT);
--rollback ALTER TABLE KNOWLEDGE_TICKET DROP COLUMN SUBMISSION_LABELS, DROP COLUMN MANUAL_LABELS;
--rollback DROP TABLE KNOWLEDGE_WORKSPACE_LABEL;
