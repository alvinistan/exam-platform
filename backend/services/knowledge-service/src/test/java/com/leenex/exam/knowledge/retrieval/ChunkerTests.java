package com.leenex.exam.knowledge.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Splitting page text into search chunks. */
class ChunkerTests {

    private static String sentences(String word, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            b.append("The ").append(word).append(" sentence number ").append(i).append(" explains one idea clearly. ");
        }
        return b.toString().strip();
    }

    @Test
    void aShortPageIsOneChunkAndBlankPagesAreSkipped() {
        List<Chunker.Piece> p = Chunker.split(List.of(new Chunker.Page(1, "Cells   are the\n\n\n\nbasic units of life."),
                new Chunker.Page(2, "   ")), List.of());
        assertThat(p).hasSize(1);
        assertThat(p.getFirst().text()).isEqualTo("Cells are the\n\nbasic units of life.");
        assertThat(p.getFirst().pageFrom()).isEqualTo(1);
        assertThat(p.getFirst().sectionId()).isNull();
    }

    @Test
    void longTextIsCutAtSentencesWithinTheSizeLimitsAndOverlaps() {
        List<Chunker.Piece> p = Chunker.split(List.of(new Chunker.Page(1, sentences("enzyme", 120))), List.of());
        assertThat(p.size()).isGreaterThan(3);
        for (int i = 0; i < p.size(); i++) {
            String t = p.get(i).text();
            assertThat(t.length()).isLessThanOrEqualTo(Chunker.MAX);
            if (i < p.size() - 1) {
                assertThat(t.length()).isGreaterThanOrEqualTo(Chunker.MIN - 2);
                assertThat(t).endsWith(".");
                // the next chunk starts inside this one (overlap)
                String nextStart = p.get(i + 1).text().substring(0, 30);
                assertThat(t).contains(nextStart);
            }
        }
    }

    @Test
    void pagesOfALeftOutSectionInsideAnApprovedChapterAreNotIndexed() {
        UUID chapter = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        UUID reviewQuestions = UUID.randomUUID();
        List<Chunker.Piece> p = Chunker.split(List.of(
                new Chunker.Page(1, "Photosynthesis takes place in the chloroplasts of leaf cells."),
                new Chunker.Page(2, "Light energy is absorbed by chlorophyll in the thylakoids."),
                new Chunker.Page(3, "1. Where does photosynthesis take place? a. roots b. chloroplasts")), List.of(
                new Chunker.Section(chapter, 1, 1, 3),
                new Chunker.Section(topic, 2, 1, 2),
                new Chunker.Section(reviewQuestions, 2, 3, 3, true)));
        assertThat(p).hasSize(1);
        assertThat(p.getFirst().sectionId()).isEqualTo(topic);
        assertThat(p.getFirst().pageTo()).isEqualTo(2);
        assertThat(p).noneMatch(x -> x.text().contains("a. roots"));
    }

    @Test
    void chunksStayInsideTheDeepestApprovedSectionAndKeepTheirPages() {
        UUID chapter = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        UUID chapter2 = UUID.randomUUID();
        List<Chunker.Page> pages = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            pages.add(new Chunker.Page(i, "Page " + i + " text about cells and their parts, long enough to keep."));
        }
        List<Chunker.Piece> p = Chunker.split(pages, List.of(new Chunker.Section(chapter, 1, 1, 3),
                new Chunker.Section(topic, 2, 2, 3), new Chunker.Section(chapter2, 1, 5, null)));
        assertThat(p).extracting(Chunker.Piece::sectionId).containsExactly(chapter, topic, null, chapter2, null);
        assertThat(p.get(1).pageFrom()).isEqualTo(2);
        assertThat(p.get(1).pageTo()).isEqualTo(3);
        assertThat(p.get(1).text()).contains("Page 2").contains("Page 3");
        assertThat(p.get(2).pageFrom()).isEqualTo(4);
    }

    @Test
    void aChunkSpanningPagesKnowsBothPages() {
        List<Chunker.Piece> p = Chunker.split(List.of(new Chunker.Page(7, sentences("osmosis", 10)),
                new Chunker.Page(8, sentences("diffusion", 10))), List.of());
        assertThat(p.getFirst().pageFrom()).isEqualTo(7);
        assertThat(p.getLast().pageTo()).isEqualTo(8);
        assertThat(p).anySatisfy(c -> {
            assertThat(c.pageFrom()).isEqualTo(7);
            assertThat(c.pageTo()).isEqualTo(8);
        });
    }
}
