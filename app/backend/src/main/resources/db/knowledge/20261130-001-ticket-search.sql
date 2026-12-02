--liquibase formatted sql
--changeset betterf:20261130-001-ticket-search
ALTER TABLE KNOWLEDGE_TICKET ADD COLUMN SEARCH_DOCUMENT tsvector GENERATED ALWAYS AS (
    setweight(to_tsvector('pg_catalog.english', coalesce(CONTENT::jsonb->>'title', '')), 'A') ||
    setweight(to_tsvector('pg_catalog.english', coalesce(CONTENT::jsonb->>'capture', '')), 'B') ||
    setweight(jsonb_to_tsvector('pg_catalog.english',
        jsonb_path_query_array(CONTENT::jsonb, '$.details[*].text'), '["string"]'::jsonb), 'C')
) STORED;
CREATE INDEX KNOWLEDGE_TICKET_SEARCH ON KNOWLEDGE_TICKET USING GIN (SEARCH_DOCUMENT);
--rollback DROP INDEX KNOWLEDGE_TICKET_SEARCH;
--rollback ALTER TABLE KNOWLEDGE_TICKET DROP COLUMN SEARCH_DOCUMENT;
