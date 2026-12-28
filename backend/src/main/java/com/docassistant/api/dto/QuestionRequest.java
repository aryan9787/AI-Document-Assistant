package com.docassistant.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record QuestionRequest(
        @NotBlank(message = "Please enter a question.")
        @Size(max = 500, message = "Question must be 500 characters or fewer.")
        String question
) {
}
