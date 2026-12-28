package com.docassistant.document;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import com.docassistant.support.TestPdfFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfValidationTest {

    private PdfValidator validator;

    @BeforeEach
    void setUp() {
        validator = new PdfValidator(new AppProperties());
    }

    @Test
    void acceptsValidTextPdfAndSanitizesFilename() throws Exception {
        byte[] pdf = TestPdfFactory.createTextPdf(List.of("This is a valid PDF document with readable text content."));
        MockMultipartFile file = new MockMultipartFile("file", "../../folder/report.pdf", "application/pdf", pdf);

        PdfValidator.ValidatedPdf result = validator.validate(file);
        assertThat(result.displayFilename()).isEqualTo("report.pdf");
        assertThat(result.pageCount()).isEqualTo(1);
        assertThat(result.contentSha256()).hasSize(64);
    }

    @Test
    void rejectsNonPdfExtension() {
        MockMultipartFile file = new MockMultipartFile("file", "notes.txt", "text/plain",
                "hello world".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo("INVALID_FILE_TYPE");
    }

    @Test
    void rejectsFakePdfByContentMagicBytes() {
        MockMultipartFile file = new MockMultipartFile("file", "fake.pdf", "application/pdf",
                "This is actually plain text pretending to be a PDF.".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo("INVALID_PDF_CONTENT");
    }

    @Test
    void rejectsCorruptPdf() {
        MockMultipartFile file = new MockMultipartFile("file", "corrupt.pdf", "application/pdf",
                "%PDF-1.7\nnot valid pdf body bytes".getBytes(StandardCharsets.ISO_8859_1));
        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo("PDF_CORRUPT");
    }

    @Test
    void rejectsEncryptedPdf() throws Exception {
        byte[] pdf = TestPdfFactory.createEncryptedPdf("Secret text inside encrypted PDF document.");
        MockMultipartFile file = new MockMultipartFile("file", "secret.pdf", "application/pdf", pdf);
        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo("PDF_ENCRYPTED");
    }

    @Test
    void rejectsImageOnlyOrBlankPdf() throws Exception {
        byte[] pdf = TestPdfFactory.createBlankPdf(2);
        MockMultipartFile file = new MockMultipartFile("file", "scanned.pdf", "application/pdf", pdf);
        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo("PDF_IMAGE_ONLY");
    }

    @Test
    void rejectsPdfExceeding50Pages() throws Exception {
        List<String> pages = IntStream.rangeClosed(1, 51)
                .mapToObj(i -> "Page number " + i + " sample text content.")
                .toList();
        byte[] pdf = TestPdfFactory.createTextPdf(pages);
        MockMultipartFile file = new MockMultipartFile("file", "too-long.pdf", "application/pdf", pdf);

        assertThatThrownBy(() -> validator.validate(file))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo("PDF_TOO_MANY_PAGES");
    }
}
