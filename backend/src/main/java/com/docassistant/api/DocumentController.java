package com.docassistant.api;

import com.docassistant.api.dto.DocumentResponse;
import com.docassistant.config.ApiRequestFilter;
import com.docassistant.document.DocumentEntity;
import com.docassistant.document.DocumentService;
import com.docassistant.session.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/documents")
@Tag(name = "Documents", description = "Upload, list, and delete PDF documents within your anonymous session")
public class DocumentController {

    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Upload a PDF document for background ingestion")
    public ResponseEntity<DocumentResponse> uploadDocument(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request
    ) {
        UUID sessionId = (UUID) request.getAttribute(SessionService.SESSION_ID_ATTR);
        String ipHash = (String) request.getAttribute(ApiRequestFilter.IP_HASH_ATTR);

        DocumentEntity saved = documentService.uploadDocument(sessionId, ipHash, file);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DocumentResponse.from(saved));
    }

    @GetMapping
    @Operation(summary = "List uploaded documents and their processing statuses for the current session")
    public List<DocumentResponse> listDocuments(HttpServletRequest request) {
        UUID sessionId = (UUID) request.getAttribute(SessionService.SESSION_ID_ATTR);
        return documentService.listDocuments(sessionId).stream()
                .map(DocumentResponse::from)
                .toList();
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete a document from the current session (does not reset upload quotas)")
    public ResponseEntity<Void> deleteDocument(@PathVariable("id") UUID id, HttpServletRequest request) {
        UUID sessionId = (UUID) request.getAttribute(SessionService.SESSION_ID_ATTR);
        documentService.deleteDocument(sessionId, id);
        return ResponseEntity.noContent().build();
    }
}
