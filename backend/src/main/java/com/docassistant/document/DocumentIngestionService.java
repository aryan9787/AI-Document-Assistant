package com.docassistant.document;

import com.docassistant.session.SessionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Idempotent document ingestion pipeline:
 * 1. Marks document PROCESSING
 * 2. Extracts and cleans text page-by-page with Apache PDFBox
 * 3. Chunks text with configurable size & overlap while keeping page numbers
 * 4. Embeds each chunk using per-session EmbeddingCacheService
 * 5. Atomically replaces any previous chunks for this document, marks READY,
 *    bumps session doc_version, and deletes the temporary PDF blob.
 */
@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private static final String DELETE_CHUNKS_SQL = "DELETE FROM document_chunks WHERE document_id = ?";
    private static final String INSERT_CHUNK_SQL = """
            INSERT INTO document_chunks
                (document_id, session_id, chunk_index, page_number, content, content_sha256, token_count, embedding, created_at)
            VALUES
                (?, ?, ?, ?, ?, ?, ?, CAST(? AS vector), NOW())
            """;

    private final DocumentRepository documentRepository;
    private final DocumentBlobRepository documentBlobRepository;
    private final PdfTextExtractor pdfTextExtractor;
    private final TextChunker textChunker;
    private final EmbeddingCacheService embeddingCacheService;
    private final SessionService sessionService;
    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    public DocumentIngestionService(
            DocumentRepository documentRepository,
            DocumentBlobRepository documentBlobRepository,
            PdfTextExtractor pdfTextExtractor,
            TextChunker textChunker,
            EmbeddingCacheService embeddingCacheService,
            SessionService sessionService,
            JdbcTemplate jdbcTemplate,
            TransactionTemplate transactionTemplate
    ) {
        this.documentRepository = documentRepository;
        this.documentBlobRepository = documentBlobRepository;
        this.pdfTextExtractor = pdfTextExtractor;
        this.textChunker = textChunker;
        this.embeddingCacheService = embeddingCacheService;
        this.sessionService = sessionService;
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
    }

    public void ingestDocument(UUID documentId) throws IOException {
        ingestDocument(documentId, true);
    }

    public void ingestDocument(UUID documentId, boolean useEmbeddingCache) throws IOException {
        DocumentEntity doc = documentRepository.findById(documentId).orElse(null);
        if (doc == null) {
            log.info("Skipping ingestion for deleted document {}", documentId);
            return;
        }

        DocumentBlobEntity blob = documentBlobRepository.findById(documentId).orElse(null);
        if (blob == null) {
            if (doc.getStatus() == DocumentStatus.READY) {
                log.info("Document {} is already READY and blob was cleaned up; skipping.", documentId);
                return;
            }
            throw new IllegalStateException("Temporary PDF payload is missing for document " + documentId);
        }

        // 1. Mark PROCESSING in its own short transaction so UI polling sees progress immediately
        transactionTemplate.executeWithoutResult(status -> {
            documentRepository.findById(documentId).ifPresent(d -> {
                d.setStatus(DocumentStatus.PROCESSING);
                d.setErrorMessage(null);
                d.setUpdatedAt(Instant.now());
                documentRepository.save(d);
            });
        });

        // 2. Extract and chunk outside DB transaction (no long locks during PDF parsing or AI calls)
        List<PdfTextExtractor.ExtractedPage> pages = pdfTextExtractor.extractPages(blob.getContent());
        List<TextChunker.TextChunk> chunks = textChunker.chunkPages(pages);
        if (chunks.isEmpty()) {
            throw new IllegalStateException("No extractable text chunks found in PDF.");
        }

        // 3. Embed each chunk (leveraging per-session embedding cache)
        // If Bedrock fails mid-document in auto mode and falls back to MOCK, re-embed any prior chunks
        // with MOCK so all chunks of this document share one consistent vector space.
        List<PreparedChunk> prepared = new ArrayList<>(chunks.size());
        String documentProvider = null;
        boolean reembedAsMock = false;

        for (TextChunker.TextChunk chunk : chunks) {
            EmbeddingCacheService.CachedEmbedding emb = embeddingCacheService.getOrCompute(
                    doc.getSessionId(), "EMBED_CHUNK", chunk.content(), useEmbeddingCache, false);
            if (documentProvider == null) {
                documentProvider = emb.providerUsed();
            } else if (!documentProvider.equals(emb.providerUsed())) {
                reembedAsMock = true;
                break;
            }
            prepared.add(new PreparedChunk(
                    chunk.chunkIndex(),
                    chunk.pageNumber(),
                    chunk.content(),
                    emb.contentSha256(),
                    emb.tokenCount(),
                    VectorCodec.toPgVectorLiteral(emb.vector())
            ));
        }

        if (reembedAsMock) {
            prepared.clear();
            documentProvider = "MOCK";
            for (TextChunker.TextChunk chunk : chunks) {
                EmbeddingCacheService.CachedEmbedding emb = embeddingCacheService.getOrCompute(
                        doc.getSessionId(), "EMBED_CHUNK", chunk.content(), useEmbeddingCache, true);
                prepared.add(new PreparedChunk(
                        chunk.chunkIndex(),
                        chunk.pageNumber(),
                        chunk.content(),
                        emb.contentSha256(),
                        emb.tokenCount(),
                        VectorCodec.toPgVectorLiteral(emb.vector())
                ));
            }
        }

        final String finalProvider = documentProvider != null ? documentProvider : "MOCK";

        // 4. Atomically replace chunks (strictly idempotent on retries), mark READY, delete temp blob
        transactionTemplate.executeWithoutResult(status -> {
            DocumentEntity latest = documentRepository.findById(documentId).orElse(null);
            if (latest == null) {
                // User deleted the document while ingestion was running
                return;
            }
            jdbcTemplate.update(DELETE_CHUNKS_SQL, documentId);
            for (PreparedChunk pc : prepared) {
                jdbcTemplate.update(
                        INSERT_CHUNK_SQL,
                        documentId,
                        latest.getSessionId(),
                        pc.chunkIndex(),
                        pc.pageNumber(),
                        pc.content(),
                        pc.contentSha256(),
                        pc.tokenCount(),
                        pc.pgVectorLiteral()
                );
            }
            latest.setStatus(DocumentStatus.READY);
            latest.setAiProvider(finalProvider);
            latest.setErrorMessage(null);
            latest.setUpdatedAt(Instant.now());
            documentRepository.save(latest);

            sessionService.bumpDocVersion(latest.getSessionId());
            documentBlobRepository.deleteById(documentId);
        });

        log.info("Ingested document {}: pages={}, chunks={}, aiProvider={}",
                documentId, pages.size(), prepared.size(), finalProvider);
    }

    private record PreparedChunk(
            int chunkIndex,
            int pageNumber,
            String content,
            String contentSha256,
            int tokenCount,
            String pgVectorLiteral
    ) {
    }
}
