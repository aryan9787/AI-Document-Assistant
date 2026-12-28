package com.docassistant.document;

import com.docassistant.api.error.ApiException;
import com.docassistant.config.AppProperties;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Validates uploaded PDF files strictly by extension, size, magic bytes,
 * PDF structure (via Apache PDFBox), encryption status, page count, and
 * presence of extractable text (rejecting scanned/image-only PDFs).
 */
@Component
public class PdfValidator {

    private final AppProperties properties;

    public PdfValidator(AppProperties properties) {
        this.properties = properties;
    }

    public ValidatedPdf validate(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "FILE_EMPTY", "Please choose a PDF file to upload.");
        }

        String displayName = sanitizeFilename(file.getOriginalFilename());
        if (!displayName.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FILE_TYPE", "Only PDF files (.pdf) are supported.");
        }

        long maxBytes = properties.getUpload().getMaxFileBytes();
        if (file.getSize() > maxBytes) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE",
                    "Uploaded PDF exceeds the 10 MB file size limit.");
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "FILE_UNREADABLE", "Could not read the uploaded file.");
        }

        if (bytes.length == 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "FILE_EMPTY", "The uploaded file is empty.");
        }
        if (bytes.length > maxBytes) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE",
                    "Uploaded PDF exceeds the 10 MB file size limit.");
        }

        if (!hasPdfMagicHeader(bytes)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PDF_CONTENT",
                    "The file content is not a valid PDF document.");
        }

        int pageCount;
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            if (doc.isEncrypted()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "PDF_ENCRYPTED",
                        "Encrypted or password-protected PDFs are not supported.");
            }

            pageCount = doc.getNumberOfPages();
            if (pageCount <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "PDF_CORRUPT",
                        "The uploaded PDF contains no readable pages.");
            }

            int maxPages = properties.getUpload().getMaxPages();
            if (pageCount > maxPages) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "PDF_TOO_MANY_PAGES",
                        String.format("PDF has %d pages, which exceeds the maximum limit of %d pages.", pageCount, maxPages));
            }

            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(doc);
            int nonWhitespaceChars = countNonWhitespace(text);
            if (nonWhitespaceChars < properties.getUpload().getMinExtractedChars()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "PDF_IMAGE_ONLY",
                        "This PDF has no extractable text (it appears to be scanned or image-only). OCR is not supported.");
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (InvalidPasswordException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PDF_ENCRYPTED",
                    "Encrypted or password-protected PDFs are not supported.");
        } catch (IOException | RuntimeException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "PDF_CORRUPT",
                    "The uploaded PDF is corrupt or unreadable.");
        }

        return new ValidatedPdf(displayName, bytes, sha256Hex(bytes), pageCount);
    }

    private boolean hasPdfMagicHeader(byte[] bytes) {
        int scanLimit = Math.min(bytes.length, 1024);
        String header = new String(bytes, 0, scanLimit, StandardCharsets.ISO_8859_1);
        return header.contains("%PDF-");
    }

    private int countNonWhitespace(String text) {
        if (text == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                count++;
            }
        }
        return count;
    }

    private String sanitizeFilename(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "document.pdf";
        }
        // Strip any directory traversal or path separators — display name only, never used as a file path.
        String base = rawName.replace('\\', '/');
        int lastSlash = base.lastIndexOf('/');
        if (lastSlash >= 0) {
            base = base.substring(lastSlash + 1);
        }
        base = base.replaceAll("[\\p{Cntrl}]", "").trim();
        if (base.isEmpty()) {
            return "document.pdf";
        }
        if (base.length() > 255) {
            base = base.substring(base.length() - 255);
        }
        return base;
    }

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(data));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record ValidatedPdf(
            String displayFilename,
            byte[] bytes,
            String contentSha256,
            int pageCount
    ) {
    }
}
