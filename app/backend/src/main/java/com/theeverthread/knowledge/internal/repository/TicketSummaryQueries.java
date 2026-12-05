package com.theeverthread.knowledge.internal.repository;

import com.theeverthread.knowledge.internal.entity.TicketEntity;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.time.Instant;
import java.util.List;

interface TicketSummaryQueries extends Repository<TicketEntity, Long> {
    String DETAILS_TEXT =
            """
            (SELECT string_agg(block->>'text', chr(10) || chr(10) ORDER BY position)
             FROM jsonb_array_elements(CONTENT::jsonb->'details')
                 WITH ORDINALITY AS detail(block, position))
            """;
    String LABEL_FILTER = """
            (CAST(:label AS text) = '' OR lower(T.MANUAL_LABELS)::jsonb @> CAST(lower(NULLIF(:label, '')) AS jsonb))
            """;
    String EXACT_LABEL_MATCH = "lower(T.MANUAL_LABELS)::jsonb @> CAST(lower(NULLIF(:exactLabel, '')) AS jsonb) ";
    String SEMANTIC_CANDIDATES = """
            , NEAREST AS MATERIALIZED (
                SELECT CANDIDATE.*
                FROM SEARCH_QUERY Q
                CROSS JOIN LATERAL (
                    SELECT E.TICKET_ID, E.PASSAGE, -(E.EMBEDDING <#> Q.VECTOR) AS SIMILARITY
                    FROM KNOWLEDGE_PASSAGE_EMBEDDING E
                    JOIN KNOWLEDGE_TICKET T ON T.ID = E.TICKET_ID AND T.VERSION = E.TICKET_VERSION
                    WHERE Q.VECTOR IS NOT NULL AND T.WORKSPACE_ID = :workspace
                        AND E.MODEL_NAME = :model
                        AND
            """ + LABEL_FILTER + """
                        AND (CAST(:type AS text) = '' OR T.CONTENT::jsonb->>'template' = :type)
                    ORDER BY E.EMBEDDING <#> Q.VECTOR
                    LIMIT 200
                ) CANDIDATE
            ), SEMANTIC AS (
                SELECT DISTINCT ON (TICKET_ID) TICKET_ID, PASSAGE, SIMILARITY
                FROM NEAREST WHERE SIMILARITY >= 0.38
                ORDER BY TICKET_ID, SIMILARITY DESC, PASSAGE
            )
            """;
    String SEMANTIC_MATCH = "LEFT JOIN SEMANTIC ON SEMANTIC.TICKET_ID = T.ID\n";
    String SUMMARY_FIELDS =
            """
            T.ID, CONTENT::jsonb->>'title' AS TITLE,
            LEFT(CONTENT::jsonb->>'capture', 280) AS CAPTURE_PREVIEW,
            CONTENT::jsonb->>'template' AS DETAILS_TYPE,
            AUTHOR_NAME, T.CREATED_AT, CLASSIFICATION_STATUS, CAST(ATTRIBUTES AS text) AS ATTRIBUTES, MANUAL_LABELS AS "manualLabels"
            """;

    @Query(value = "SELECT " + SUMMARY_FIELDS + """
            FROM KNOWLEDGE_TICKET T
            WHERE WORKSPACE_ID = :workspace AND (CAST(:type AS text) = '' OR CONTENT::jsonb->>'template' = :type)
              AND
            """ + LABEL_FILTER + """
              AND (CAST(:cursorId AS bigint) IS NULL OR (CREATED_AT, ID) < (CAST(:cursorTime AS timestamptz), :cursorId))
            ORDER BY CREATED_AT DESC, ID DESC LIMIT :limit
            """, nativeQuery = true)
    List<SummaryRow> browse(Long workspace, String type, String label, Instant cursorTime, Long cursorId, int limit);

    @Query(value = """
            WITH SEARCH_QUERY AS (SELECT plainto_tsquery('pg_catalog.english', :query) AS TERMS, CAST(NULLIF(:vector, '') AS vector(512)) AS VECTOR)
            """ + SEMANTIC_CANDIDATES + """
            , RANKED AS (
                SELECT ID, CREATED_AT, TERMS, SEMANTIC.PASSAGE,
                       (CASE WHEN to_tsvector('pg_catalog.english', CONTENT::jsonb->>'title')
                                  @@ TERMS THEN 1 ELSE 0 END)::double precision
                         + CASE WHEN SEARCH_DOCUMENT @@ TERMS THEN ts_rank(SEARCH_DOCUMENT, TERMS, 32) ELSE 0 END
                         + CASE WHEN
            """ + EXACT_LABEL_MATCH + """
                                 THEN 0.3 ELSE 0 END
                         + coalesce(SEMANTIC.SIMILARITY, 0) * 0.55 AS RELEVANCE
                FROM KNOWLEDGE_TICKET T CROSS JOIN SEARCH_QUERY
            """ + SEMANTIC_MATCH + """
                WHERE WORKSPACE_ID = :workspace AND (SEARCH_DOCUMENT @@ TERMS OR SEMANTIC.PASSAGE IS NOT NULL OR
            """ + EXACT_LABEL_MATCH + """
                )
                  AND
            """ + LABEL_FILTER + """
                  AND (CAST(:type AS text) = '' OR CONTENT::jsonb->>'template' = :type)
            ), PAGE AS MATERIALIZED (
                SELECT * FROM RANKED
                WHERE CAST(:cursorId AS bigint) IS NULL
                   OR (RELEVANCE, CREATED_AT, ID) < (:cursorRank, CAST(:cursorTime AS timestamptz), :cursorId)
                ORDER BY RELEVANCE DESC, CREATED_AT DESC, ID DESC LIMIT :limit
            )
            SELECT
            """ + SUMMARY_FIELDS + """
            , PAGE.RELEVANCE,
              CASE WHEN strpos(PREVIEW, '⟦match⟧') > 0
                   THEN LEFT(replace(PREVIEW, '⟦match⟧', ''), 280)
                   ELSE LEFT(PAGE.PASSAGE, 280) END AS MATCH_PREVIEW
            FROM PAGE JOIN KNOWLEDGE_TICKET T ON PAGE.ID = T.ID
            CROSS JOIN LATERAL (
                SELECT ts_headline('pg_catalog.english',
                    concat_ws(' ', (SELECT string_agg(name, ', ') FROM jsonb_array_elements_text(MANUAL_LABELS::jsonb) AS label(name)),
                        CONTENT::jsonb->>'capture',
            """ + DETAILS_TEXT + """
            ), PAGE.TERMS,
                    'StartSel=⟦match⟧, StopSel=⟦match⟧, MaxFragments=1, MinWords=8, MaxWords=25')
                    AS PREVIEW
            ) AS EXCERPT
            ORDER BY PAGE.RELEVANCE DESC, PAGE.CREATED_AT DESC, PAGE.ID DESC
            """, nativeQuery = true)
    List<RankedRow> search(Long workspace, String query, String vector, String model, String type, String label, String exactLabel,
            Instant cursorTime, Long cursorId, Double cursorRank, int limit);

    @Query(value = """
            WITH SEARCH_QUERY AS (
            SELECT TERMS AS REQUIRED_TERMS, replace(TERMS::text, ' & ', ' | ')::tsquery AS TERMS, CAST(NULLIF(:vector, '') AS vector(512)) AS VECTOR
            FROM (SELECT plainto_tsquery('pg_catalog.english', :question) AS TERMS) AS QUERY
            )
            """ + SEMANTIC_CANDIDATES + """
            , CANDIDATES AS MATERIALIZED (
            SELECT ID, CONTENT, MANUAL_LABELS, CREATED_AT, TERMS, SEMANTIC.PASSAGE,
               (SEARCH_DOCUMENT @@ REQUIRED_TERMS OR coalesce(
            """ + EXACT_LABEL_MATCH + """
                 , false)) AS COMPLETE_MATCH,
               CASE WHEN SEARCH_DOCUMENT @@ TERMS THEN ts_rank(SEARCH_DOCUMENT, TERMS, 32) ELSE 0 END
                   + coalesce(SEMANTIC.SIMILARITY, 0) * 0.55 AS RELEVANCE
            FROM KNOWLEDGE_TICKET T CROSS JOIN SEARCH_QUERY
            """ + SEMANTIC_MATCH + """
            WHERE WORKSPACE_ID = :workspace AND (SEARCH_DOCUMENT @@ TERMS OR SEMANTIC.PASSAGE IS NOT NULL OR
            """ + EXACT_LABEL_MATCH + """
                )
            ORDER BY COMPLETE_MATCH DESC, RELEVANCE DESC, CREATED_AT DESC, ID DESC
            LIMIT :limit
            )
            SELECT ID, MANUAL_LABELS AS "manualLabels", CONTENT::jsonb->>'title' AS TITLE, CONTENT::jsonb->>'capture' AS CAPTURE,
            CASE WHEN PASSAGE IS NOT NULL THEN PASSAGE
                WHEN length(BODY) <= 4200 THEN BODY ELSE
               LEFT(replace(ts_headline('pg_catalog.english', BODY, TERMS,
                   'StartSel=⟦match⟧, StopSel=⟦match⟧, MaxFragments=3, MinWords=25, MaxWords=95'),
                   '⟦match⟧', ''), 4200) END AS DETAILS
            FROM CANDIDATES CROSS JOIN LATERAL (SELECT
            """ + DETAILS_TEXT + """
             AS BODY) AS TEXT
            ORDER BY COMPLETE_MATCH DESC, RELEVANCE DESC, CREATED_AT DESC, ID DESC
            """, nativeQuery = true)
    List<EvidenceRow> evidence(Long workspace, String question, String vector, String model, String type, String label, String exactLabel, int limit);

    @Query(value = "SELECT set_config('hnsw.iterative_scan', 'strict_order', true)", nativeQuery = true)
    String configureVectorScan();

    interface SummaryRow {
        Long getId();
        String getTitle();
        String getCapturePreview();
        String getDetailsType();
        String getAuthorName();
        Instant getCreatedAt();
        String getClassificationStatus();
        String getAttributes();
        String getManualLabels();
    }

    interface RankedRow extends SummaryRow {
        double getRelevance();
        String getMatchPreview();
    }

    interface EvidenceRow {
        Long getId();
        String getTitle();
        String getCapture();
        String getDetails();
        String getManualLabels();
    }
}
