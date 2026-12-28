package com.docassistant.document;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.docassistant.queue.JobQueueService;
import com.docassistant.ratelimit.RateLimitService;
import com.docassistant.session.SessionService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class DocumentService {

    private final DocumentRepository documentRepository;
    private final DocumentBlobRepository documentBlobRepository;
    private final PdfValidator pdfValidator;
    private final RateLimitService rateLimitService;
    private final SessionService sessionService;
    private final JobQueueService jobQueueService;
    private final AppProperties properties;

    public DocumentService(
            DocumentRepository documentRepository,
            DocumentBlobRepository documentBlobRepository,
            PdfValidator pdfValidator,
            RateLimitService rateLimitService,
            SessionService sessionService,
            JobQueueService jobQueueService,
            AppProperties properties
    ) {
        this.documentRepository = documentRepository;
        this.documentBlobRepository = documentBlobRepository;
        this.pdfValidator = pdfValidator;
        this.rateLimitService = rateLimitService;
        this.sessionService = sessionService;
        this.jobQueueService = jobQueueService;
        this.properties = properties;
    }

    @Transactional
    public DocumentEntity uploadDocument(UUID sessionId, String ipHash, MultipartFile file) {
        long existingCount = documentRepository.countBySessionId(sessionId);
        int maxDocs = properties.getUpload().getMaxDocsPerSession();
        if (existingCount >= maxDocs) {
            throw new ApiException(HttpStatus.CONFLICT, "SESSION_DOCUMENT_LIMIT",
                    String.format("You can store up to %d documents per session. Delete one to upload another.", maxDocs));
        }

        PdfValidator.ValidatedPdf validated = pdfValidator.validate(file);

        // Enforce server-side IP and global upload + page limits atomically before persisting.
        rateLimitService.consumeUploadQuota(ipHash, validated.pageCount());

        return persistQueuedDocument(sessionId, validated, true);
    }

    /**
     * Persists a validated PDF for internal local evaluation without consuming public rate-limit quotas
     * or enqueuing a duplicate background job (eval ingests synchronously to compare cached vs uncached runs).
     */
    @Transactional
    public DocumentEntity uploadForEvaluation(UUID sessionId, MultipartFile file) {
        PdfValidator.ValidatedPdf validated = pdfValidator.validate(file);
        return persistQueuedDocument(sessionId, validated, false);
    }

    private DocumentEntity persistQueuedDocument(UUID sessionId, PdfValidator.ValidatedPdf validated, boolean enqueueJob) {
        Instant now = Instant.now();
        UUID documentId = UUID.randomUUID();

        DocumentEntity entity = new DocumentEntity();
        entity.setId(documentId);
        entity.setSessionId(sessionId);
        entity.setOriginalFilename(validated.displayFilename());
        entity.setContentSha256(validated.contentSha256());
        entity.setSizeBytes(validated.bytes().length);
        entity.setPageCount(validated.pageCount());
        entity.setStatus(DocumentStatus.QUEUED);
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        documentRepository.save(entity);
        documentBlobRepository.save(new DocumentBlobEntity(documentId, validated.bytes(), now));
        if (enqueueJob) {
            jobQueueService.enqueue(
                    JobQueueService.TYPE_INGEST_DOCUMENT,
                    documentId,
                    "{\"documentId\":\"" + documentId + "\"}"
            );
        }

        return entity;
    }

    @Transactional(readOnly = true)
    public List<DocumentEntity> listDocuments(UUID sessionId) {
        return documentRepository.findBySessionIdOrderByCreatedAtDesc(sessionId);
    }

    @Transactional
    public void deleteDocument(UUID sessionId, UUID documentId) {
        DocumentEntity doc = documentRepository.findByIdAndSessionId(documentId, sessionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_NOT_FOUND",
                        "Document was not found in your session."));

        documentRepository.delete(doc);
        // Bump session doc version to invalidate cached answers; rate limit counters are intentionally untouched.
        sessionService.bumpDocVersion(sessionId);
    }
}
