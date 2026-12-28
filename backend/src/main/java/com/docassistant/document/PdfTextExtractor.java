package com.docassistant.document;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Extracts and cleans text page-by-page from a PDF byte array while keeping 1-based page numbers.
 */
@Component
public class PdfTextExtractor {

    public List<ExtractedPage> extractPages(byte[] pdfBytes) throws IOException {
        List<ExtractedPage> pages = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            int totalPages = doc.getNumberOfPages();
            for (int pageNum = 1; pageNum <= totalPages; pageNum++) {
                stripper.setStartPage(pageNum);
                stripper.setEndPage(pageNum);
                String raw = stripper.getText(doc);
                String cleaned = cleanText(raw);
                if (!cleaned.isEmpty()) {
                    pages.add(new ExtractedPage(pageNum, cleaned));
                }
            }
        }
        return pages;
    }

    public String cleanText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        // Strip NUL bytes and non-printable control chars except line breaks and tabs
        String s = raw.replace("\u0000", "")
                .replaceAll("[\\p{Cntrl}&&[^\\r\\n\\t]]", " ");
        // Join words split by hyphen at line breaks
        s = s.replaceAll("-\\s*\\R\\s*", "");
        // Normalize Windows/Mac newlines and collapse excessive blank lines
        s = s.replace("\r\n", "\n").replace("\r", "\n");
        s = s.replaceAll("[ \\t]+", " ");
        s = s.replaceAll("\\n{3,}", "\n\n");
        // Trim each line
        String[] lines = s.split("\n");
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < lines.length; i++) {
            String trimmed = lines[i].trim();
            if (!trimmed.isEmpty()) {
                if (!out.isEmpty()) {
                    out.append('\n');
                }
                out.append(trimmed);
            }
        }
        return out.toString().trim();
    }

    public record ExtractedPage(int pageNumber, String text) {
    }
}
