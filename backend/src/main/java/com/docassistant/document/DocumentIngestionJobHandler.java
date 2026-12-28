package com.docassistant.document;

import com.docassistant.queue.JobEntity;
import com.docassistant.queue.JobHandler;
import com.docassistant.queue.JobQueueService;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class DocumentIngestionJobHandler implements JobHandler {

    private final DocumentIngestionService ingestionService;

    public DocumentIngestionJobHandler(DocumentIngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @Override
    public String getType() {
        return JobQueueService.TYPE_INGEST_DOCUMENT;
    }

    @Override
    public void execute(JobEntity job) throws Exception {
        UUID documentId = job.getDocumentId();
        if (documentId == null) {
            throw new IllegalArgumentException("INGEST_DOCUMENT job is missing document_id");
        }
        ingestionService.ingestDocument(documentId);
    }
}
