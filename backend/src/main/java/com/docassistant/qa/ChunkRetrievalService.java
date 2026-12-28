package com.docassistant.qa;

import com.docassistant.document.VectorCodec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Retrieves top-k most similar chunks for a session using pgvector cosine similarity.
 * Strictly enforces session isolation in SQL (c.session_id = ?) and matches embedding provider vector space.
 */
@Service
public class ChunkRetrievalService {

    private static final String RETRIEVE_BY_PROVIDER_SQL = """
            SELECT c.id,
                   c.document_id,
                   d.original_filename,
                   c.page_number,
                   c.content,
                   1 - (c.embedding <=> CAST(? AS vector)) AS similarity
            FROM document_chunks c
            JOIN documents d ON d.id = c.document_id
            WHERE c.session_id = ?
              AND d.status = 'READY'
              AND COALESCE(d.ai_provider, 'MOCK') = ?
            ORDER BY c.embedding <=> CAST(? AS vector) ASC
            LIMIT ?
            """;

    private static final String COUNT_READY_DOCS_SQL = """
            SELECT COUNT(*) FROM documents
            WHERE session_id = ? AND status = 'READY'
            """;

    private static final String READY_PROVIDERS_SQL = """
            SELECT DISTINCT COALESCE(ai_provider, 'MOCK')
            FROM documents
            WHERE session_id = ? AND status = 'READY'
            """;

    private final JdbcTemplate jdbcTemplate;

    public ChunkRetrievalService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public boolean hasReadyDocuments(UUID sessionId) {
        Integer count = jdbcTemplate.queryForObject(COUNT_READY_DOCS_SQL, Integer.class, sessionId);
        return count != null && count > 0;
    }

    public List<String> findReadyDocumentProviders(UUID sessionId) {
        return jdbcTemplate.queryForList(READY_PROVIDERS_SQL, String.class, sessionId);
    }

    public List<RetrievedChunk> retrieveTopK(UUID sessionId, float[] queryEmbedding, String embeddingProvider, int topK) {
        String pgVector = VectorCodec.toPgVectorLiteral(queryEmbedding);
        return jdbcTemplate.query(
                RETRIEVE_BY_PROVIDER_SQL,
                (rs, rowNum) -> new RetrievedChunk(
                        rs.getLong("id"),
                        rs.getObject("document_id", UUID.class),
                        rs.getString("original_filename"),
                        rs.getInt("page_number"),
                        rs.getString("content"),
                        rs.getDouble("similarity")
                ),
                pgVector,
                sessionId,
                embeddingProvider,
                pgVector,
                Math.max(1, topK)
        );
    }

    public record RetrievedChunk(
            long chunkId,
            UUID documentId,
            String fileName,
            int pageNumber,
            String content,
            double similarity
    ) {
    }
}
