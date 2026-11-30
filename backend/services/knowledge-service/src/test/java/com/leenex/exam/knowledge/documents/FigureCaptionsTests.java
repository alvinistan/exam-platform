package com.leenex.exam.knowledge.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.leenex.exam.knowledge.autopilot.FigureQuestionsForTests;
import org.junit.jupiter.api.Test;

/** Finding figure captions in page text (no database). */
class FigureCaptionsTests {

    @Test
    void aCaptionStartsALineAndRunsToABlankLine() {
        assertThat(FigureFinder.captions("""
                Cells divide often.
                FIGURE 4.7 (a) A plant cell and (b) an animal cell are shown. Both
                have a nucleus.

                The next paragraph.""")).singleElement().satisfies(c -> {
            assertThat(c.label()).isEqualTo("4.7");
            assertThat(c.text()).isEqualTo("(a) A plant cell and (b) an animal cell are shown. Both have a nucleus.");
        });
    }

    @Test
    void aCaptionStopsAtItsCreditOrAfterThreeSentences() {
        assertThat(FigureFinder.captions("""
                FIGURE 1.4 The diversity of scientific fields includes astronomy and biology. (credit: "Image Editor"/Flickr) There
                is no complete agreement when it comes to defining what the natural sciences include."""))
                .singleElement().satisfies(c -> assertThat(c.text())
                        .isEqualTo("The diversity of scientific fields includes astronomy and biology."));
        assertThat(FigureFinder.captions("Figure 2.1 One cell. Two cells divide. Three cells grow. Body text goes on here."))
                .singleElement().satisfies(c -> assertThat(c.text()).isEqualTo("One cell. Two cells divide. Three cells grow."));
    }

    @Test
    void aPhotoTooBigAsPngIsKeptAsAJpegUnderTwoMegabytes() throws Exception {
        java.awt.image.BufferedImage noisy = new java.awt.image.BufferedImage(1400, 1000,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.util.Random random = new java.util.Random(7);
        for (int x = 0; x < 1400; x++) {
            for (int y = 0; y < 1000; y++) {
                noisy.setRGB(x, y, random.nextInt(0xFFFFFF));
            }
        }
        FigureFinder.Encoded file = FigureFinder.encode(noisy);
        assertThat(file.contentType()).isEqualTo("image/jpeg");
        assertThat(file.bytes().length).isLessThan(FigureFinder.MAX_BYTES);

        java.awt.image.BufferedImage drawing = new java.awt.image.BufferedImage(1400, 1000,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        assertThat(FigureFinder.encode(drawing).contentType()).as("a plain drawing stays PNG").isEqualTo("image/png");
    }

    @Test
    void mentionsInsideASentenceAreNotCaptions() {
        assertThat(FigureFinder.captions("As Figure 4.7 shows, cells divide.\nSee figure 2.1 for more.")).isEmpty();
    }

    @Test
    void eachLabelCountsOnceAndShortTextIsIgnored() {
        assertThat(FigureFinder.captions("Figure 1.1 A red blood cell carries oxygen.\nFigure 1.1 A red blood cell again."
                + "\nFig. 1.2 Too short\nFigure 1.3: The heart pumps blood around the body."))
                .extracting(FigureFinder.Caption::label).containsExactly("1.1", "1.3");
    }

    @Test
    void theOptionIsTheCaptionsFirstSentenceWithoutItsLetter() {
        assertThat(FigureQuestionsForTests.firstSentence("(a) A plant cell has a wall. It also has chloroplasts."))
                .isEqualTo("A plant cell has a wall.");
        assertThat(FigureQuestionsForTests.firstSentence("Tiny. Then more.")).isNull();
    }
}
