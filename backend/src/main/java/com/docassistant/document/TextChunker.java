package com.docassistant.document;

import com.docassistant.config.AppProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits extracted page texts into overlapping character chunks while preserving
 * exact page numbers and avoiding mid-word splits where possible.
 */
@Component
public class TextChunker {

    private final AppProperties properties;

    public TextChunker(AppProperties properties) {
        this.properties = properties;
    }

    public List<TextChunk> chunkPages(List<PdfTextExtractor.ExtractedPage> pages) {
        int chunkSize = Math.max(100, properties.getChunking().getChunkSizeChars());
        int overlap = Math.max(0, Math.min(properties.getChunking().getChunkOverlapChars(), chunkSize / 2));
        return chunkPages(pages, chunkSize, overlap);
    }

    public List<TextChunk> chunkPages(List<PdfTextExtractor.ExtractedPage> pages, int chunkSize, int overlap) {
        int safeSize = Math.max(50, chunkSize);
        int safeOverlap = Math.max(0, Math.min(overlap, safeSize - 1));

        List<TextChunk> chunks = new ArrayList<>();
        int chunkIndex = 0;

        for (PdfTextExtractor.ExtractedPage page : pages) {
            String text = page.text();
            if (text == null || text.isBlank()) {
                continue;
            }

            int start = 0;
            int length = text.length();
            while (start < length) {
                int targetEnd = Math.min(start + safeSize, length);
                int end = findCleanBreak(text, start, targetEnd, length);

                String slice = text.substring(start, end).trim();
                if (!slice.isEmpty()) {
                    chunks.add(new TextChunk(chunkIndex++, page.pageNumber(), slice));
                }

                if (end >= length) {
                    break;
                }

                int nextStart = Math.max(start + 1, end - safeOverlap);
                // Advance nextStart past a partial word if we landed mid-word
                if (nextStart > 0 && nextStart < length && !Character.isWhitespace(text.charAt(nextStart - 1))) {
                    int spaceAhead = text.indexOf(' ', nextStart);
                    if (spaceAhead > nextStart && spaceAhead < end) {
                        nextStart = spaceAhead + 1;
                    }
                }
                start = nextStart;
            }
        }
        return chunks;
    }

    private int findCleanBreak(String text, int start, int targetEnd, int length) {
        if (targetEnd >= length) {
            return length;
        }
        int minAcceptable = start + (int) ((targetEnd - start) * 0.65);

        // Prefer sentence end or paragraph break
        for (int i = targetEnd; i >= minAcceptable; i--) {
            char c = text.charAt(i - 1);
            if (c == '\n' || c == '.' || c == '?' || c == '!') {
                if (i == length || Character.isWhitespace(text.charAt(i))) {
                    return i;
                }
            }
        }

        // Fall back to word boundary
        for (int i = targetEnd; i >= minAcceptable; i--) {
            if (Character.isWhitespace(text.charAt(i - 1))) {
                return i;
            }
        }
        return targetEnd;
    }

    public record TextChunk(int chunkIndex, int pageNumber, String content) {
    }
}
