package com.nevgiu.hrai.candidate.semantic;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.ArrayList;

/** Adapts domain chunks to Spring AI PgVectorStore documents with mandatory tenant filters. */
@Repository
class CvSemanticIndexRepository {
    private final VectorStore vectorStore;
    private final JdbcTemplate jdbc;

    CvSemanticIndexRepository(VectorStore vectorStore, JdbcTemplate jdbc) {
        this.vectorStore = vectorStore;
        this.jdbc = jdbc;
    }

    /** Replaces every chunk for one tenant-owned document as a single independent transaction. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    void replace(CvSemanticSource source, List<CvSemanticChunk> chunks) {
        // Delete and add share one database transaction. A failed embedding call or insert therefore
        // restores the previous index instead of leaving the document only partially searchable.
        try {
            // V6 exposes tenant and document ownership as generated relational columns. Deleting through those
            // columns avoids PgVectorStore's dynamically rendered JSONPath DELETE, which failed for every pending
            // staging document with a PostgreSQL exception before insertion was reached. Parameters also prevent
            // tenant/document values from becoming SQL syntax.
            jdbc.update("DELETE FROM cv_semantic_chunks WHERE organization_id = ? AND document_id = ?",
                    source.organizationId(), source.documentId());
        } catch (RuntimeException exception) {
            throw CvSemanticIndexingException.at(CvSemanticIndexingStage.DELETE_EXISTING, exception);
        }
        if (chunks.isEmpty()) return;
        try {
            vectorStore.add(chunks.stream().map(chunk -> document(source, chunk)).toList());
        } catch (RuntimeException exception) {
            throw CvSemanticIndexingException.at(CvSemanticIndexingStage.INSERT_REPLACEMENT, exception);
        }
    }

    /**
     * Executes semantic retrieval through Spring AI with an organization filter that is always present.
     * Candidate IDs are optional narrowing constraints and can never replace or widen the tenant boundary.
     */
    List<CvSemanticMatch> search(String organizationId, String query, List<Long> candidateIds, int limit) {
        FilterExpressionBuilder filters = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op scope = filters.eq("organizationId", organizationId);
        if (candidateIds != null && !candidateIds.isEmpty()) {
            // Use the List<Object> overload deliberately. Passing List<String> selects the varargs overload and
            // produces a nested JSON-filter value that cannot match the scalar candidateId metadata.
            List<Object> candidateFilter = candidateIds.stream()
                    .map(candidateId -> (Object) String.valueOf(candidateId)).toList();
            scope = filters.and(scope, filters.in("candidateId", candidateFilter));
        }
        SearchRequest request = SearchRequest.builder().query(query).topK(limit)
                // Accept all scores at this storage boundary; later retrieval policy owns quality thresholds.
                .similarityThresholdAll().filterExpression(scope.build()).build();
        return vectorStore.similaritySearch(request).stream().map(this::match).toList();
    }

    /**
     * Retrieves chunks containing at least one explicit professional term without invoking the embedding provider.
     * LIKE is only a coarse, parameterized prefilter; the chat layer performs complete-term matching before ranking.
     */
    List<CvSemanticMatch> searchExplicitTerms(String organizationId, List<String> terms, int limit) {
        String predicates = String.join(" OR ", terms.stream()
                .map(ignored -> "LOWER(content) LIKE ? ESCAPE E'\\\\'")
                .toList());
        String sql = """
                SELECT candidate_id, document_id, page_number, content, source_version
                FROM cv_semantic_chunks
                WHERE organization_id = ?
                  AND (%s)
                ORDER BY indexed_at DESC, document_id, chunk_index
                LIMIT ?
                """.formatted(predicates);
        List<Object> parameters = new ArrayList<>();
        parameters.add(organizationId);
        terms.stream().map(this::likePattern).forEach(parameters::add);
        parameters.add(limit);
        return jdbc.query(sql, (result, row) -> new CvSemanticMatch(
                result.getLong("candidate_id"), result.getLong("document_id"),
                result.getObject("page_number", Integer.class), result.getString("content"), 0,
                Instant.parse(result.getString("source_version"))), parameters.toArray());
    }

    /**
     * Finds missing or stale indexes without loading extracted text. Legacy sub-microsecond source versions
     * are stale even if PostgreSQL rounds their string representation to a matching timestamp on cast.
     */
    List<CvSemanticIndexTarget> findPending(int limit) {
        return jdbc.query("""
                SELECT document.id AS document_id, document.organization_id
                FROM cv_documents document
                WHERE document.status = 'IMPORTED'
                  AND document.candidate_id IS NOT NULL
                  AND NOT EXISTS (
                    SELECT 1 FROM cv_semantic_chunks chunk
                    WHERE chunk.document_id = document.id
                      AND chunk.organization_id = document.organization_id
                      AND chunk.source_version !~ '[.][0-9]{6}[0-9]*[1-9][0-9]*Z$'
                      AND chunk.source_version::timestamptz = COALESCE(document.reprocessed_at, document.imported_at)
                  )
                ORDER BY COALESCE(document.reprocessed_at, document.imported_at), document.id
                LIMIT ?
                """, (result, row) -> new CvSemanticIndexTarget(
                result.getLong("document_id"), result.getString("organization_id")), limit);
    }

    private Document document(CvSemanticSource source, CvSemanticChunk chunk) {
        // IDs are deterministic so retries are idempotent. Tenant ownership remains metadata as well,
        // because every Spring AI search/delete must include it as a portable filter expression.
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("organizationId", source.organizationId());
        metadata.put("candidateId", String.valueOf(source.candidateId()));
        metadata.put("documentId", String.valueOf(source.documentId()));
        if (chunk.pageNumber() != null) metadata.put("pageNumber", chunk.pageNumber());
        metadata.put("chunkIndex", chunk.index());
        metadata.put("sourceVersion", source.sourceVersion().toString());
        String identity = source.organizationId() + ":" + source.documentId() + ":" + chunk.index();
        return new Document(UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString(),
                chunk.content(), metadata);
    }

    private CvSemanticMatch match(Document document) {
        // Spring AI deserializes JSON metadata into generic values, so conversions remain defensive and explicit.
        Map<String, Object> metadata = document.getMetadata();
        Object page = metadata.get("pageNumber");
        return new CvSemanticMatch(Long.valueOf(metadata.get("candidateId").toString()),
                Long.valueOf(metadata.get("documentId").toString()),
                page == null ? null : Integer.valueOf(page.toString()), document.getText(),
                document.getScore() == null ? 0 : document.getScore(),
                Instant.parse(metadata.get("sourceVersion").toString()));
    }

    private String likePattern(String term) {
        // Escape LIKE metacharacters even though values remain JDBC parameters; this preserves literal term meaning.
        return "%" + term.toLowerCase(java.util.Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_") + "%";
    }

}
