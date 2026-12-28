package com.docassistant.api;

import com.docassistant.api.dto.QuestionRequest;
import com.docassistant.api.dto.QuestionResponse;
import com.docassistant.config.ApiRequestFilter;
import com.docassistant.qa.QuestionAnsweringService;
import com.docassistant.session.SessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/questions")
@Tag(name = "Questions", description = "Ask questions about your uploaded PDFs and receive cited answers")
public class QuestionController {

    private final QuestionAnsweringService qaService;

    public QuestionController(QuestionAnsweringService qaService) {
        this.qaService = qaService;
    }

    @PostMapping
    @Operation(summary = "Ask a question (max 500 chars) grounded only in your session's READY documents")
    public QuestionResponse askQuestion(
            @Valid @RequestBody QuestionRequest body,
            HttpServletRequest request
    ) {
        UUID sessionId = (UUID) request.getAttribute(SessionService.SESSION_ID_ATTR);
        String ipHash = (String) request.getAttribute(ApiRequestFilter.IP_HASH_ATTR);
        return qaService.ask(sessionId, ipHash, body.question());
    }
}
