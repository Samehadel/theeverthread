--liquibase formatted sql
--changeset betterf:20261201-001-ticket-embeddings splitStatements:false
--validCheckSum: 9:c94c25de582be226783e17df53a271a8
DO $migration$
DECLARE
    vector_schema text;
BEGIN
    CREATE EXTENSION IF NOT EXISTS vector;

    SELECT schema.nspname INTO STRICT vector_schema
    FROM pg_extension extension
    JOIN pg_namespace schema ON schema.oid = extension.extnamespace
    WHERE extension.extname = 'vector';

    EXECUTE format(
        'CREATE TABLE KNOWLEDGE_PASSAGE_EMBEDDING (
            TICKET_ID bigint NOT NULL REFERENCES KNOWLEDGE_TICKET(ID) ON DELETE CASCADE,
            TICKET_VERSION bigint NOT NULL,
            PASSAGE_NUMBER integer NOT NULL,
            PASSAGE text NOT NULL,
            EMBEDDING %I.vector(512) NOT NULL,
            MODEL_NAME text NOT NULL,
            PRIMARY KEY (TICKET_ID, PASSAGE_NUMBER)
        )',
        vector_schema
    );

    EXECUTE format(
        'CREATE INDEX KNOWLEDGE_PASSAGE_EMBEDDING_HNSW
         ON KNOWLEDGE_PASSAGE_EMBEDDING USING hnsw (EMBEDDING %I.vector_ip_ops)',
        vector_schema
    );
END
$migration$;
--rollback DROP TABLE KNOWLEDGE_PASSAGE_EMBEDDING;
