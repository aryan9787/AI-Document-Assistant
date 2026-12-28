package com.docassistant.document;

import com.docassistant.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TextChunkerTest {

    @Test
    void splitsLongPagesWithOverlapAndPreservesPageNumbers() {
        TextChunker chunker = new TextChunker(new AppProperties());
        String page1 = ("Sentence number one explains the architecture clearly. ".repeat(12)).trim();
        String page2 = ("Second page covers deployment details and cost controls. ".repeat(10)).trim();

        List<TextChunker.TextChunk> chunks = chunker.chunkPages(
                List.of(
                        new PdfTextExtractor.ExtractedPage(1, page1),
                        new PdfTextExtractor.ExtractedPage(2, page2)
                ),
                200,
                40
        );

        assertThat(chunks.size()).isGreaterThanOrEqualTo(4);
        assertThat(chunks.stream().map(TextChunker.TextChunk::pageNumber)).contains(1, 2);

        // Verify chunk indices are strictly sequential starting at 0
        for (int i = 0; i < chunks.size(); i++) {
            assertThat(chunks.get(i).chunkIndex()).isEqualTo(i);
            assertThat(chunks.get(i).content()).isNotBlank();
            assertThat(chunks.get(i).content().length()).isLessThanOrEqualTo(200);
        }

        // Verify overlap exists between consecutive chunks on the same page
        List<TextChunker.TextChunk> page1Chunks = chunks.stream().filter(c -> c.pageNumber() == 1).toList();
        assertThat(page1Chunks.size()).isGreaterThanOrEqualTo(2);
        String tailOfFirst = page1Chunks.get(0).content().substring(Math.max(0, page1Chunks.get(0).content().length() - 25));
        assertThat(page1Chunks.get(1).content()).contains(tailOfFirst.trim().split("\\s+")[0]);
    }
}
