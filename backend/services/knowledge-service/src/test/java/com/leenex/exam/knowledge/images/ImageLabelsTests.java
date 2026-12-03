package com.leenex.exam.knowledge.images;

import static org.assertj.core.api.Assertions.assertThat;

import com.leenex.exam.knowledge.images.ImageLabels.LabelQuestion;
import com.leenex.exam.knowledge.images.ImageLabels.Marker;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ImageLabelsTests {

    static final List<Marker> CELL = List.of(new Marker("A", 0.1, 0.2, "nucleus"), new Marker("B", 0.5, 0.5, "chloroplast"),
            new Marker("C", 0.8, 0.3, "cell wall"), new Marker("D", 0.3, 0.9, "vacuole"));

    @Test
    void markersMustHaveOneLetterEachInsideThePicture() {
        assertThat(ImageLabels.problems(CELL)).isEmpty();
        assertThat(ImageLabels.problems(List.of(new Marker("A", 0.1, 0.1, null), new Marker("A", 0.2, 0.2, null))))
                .containsExactly("Letter A is used twice.");
        assertThat(ImageLabels.problems(List.of(new Marker("a", 1.2, 0.1, null))))
                .containsExactly("Each label needs one letter from A to Z.", "Label a is outside the picture.");
    }

    @Test
    void questionsNeedFourNamedPartsWithDifferentNames() {
        assertThat(ImageLabels.questionBlocker(CELL.subList(0, 3))).isEqualTo("Name at least 4 labelled parts to make questions (3 named).");
        List<Marker> same = List.of(CELL.get(0), CELL.get(1), CELL.get(2), new Marker("D", 0.3, 0.9, " Nucleus "));
        assertThat(ImageLabels.questionBlocker(same)).contains("same name");
        assertThat(ImageLabels.questionBlocker(CELL)).isNull();
        assertThat(ImageLabels.questions(UUID.randomUUID(), 1, CELL.subList(0, 3))).isEmpty();
    }

    @Test
    void eachNamedPartGivesTwoQuestionsWithTheLabelAsTheAnswer() {
        UUID set = UUID.randomUUID();
        List<LabelQuestion> qs = ImageLabels.questions(set, 3, CELL);
        assertThat(qs).hasSize(8);
        LabelQuestion which = qs.get(2);
        assertThat(which.question()).isEqualTo("In the diagram, which letter shows the chloroplast?");
        assertThat(which.options()).containsExactly("A", "B", "C", "D");
        assertThat(which.correct()).isEqualTo("B");
        assertThat(which.difficulty()).isEqualTo("SIMPLE");
        LabelQuestion what = qs.get(3);
        assertThat(what.question()).isEqualTo("In the diagram, what is the part labelled B?");
        assertThat(what.options()).containsExactly("Cell wall", "Chloroplast", "Nucleus", "Vacuole");
        assertThat(what.correct()).isEqualTo("B");
        assertThat(what.explanation()).isEqualTo("In this diagram, B shows the chloroplast.");
        // The same labels always make the same questions, with the same ids.
        assertThat(ImageLabels.questions(set, 3, CELL)).isEqualTo(qs);
        assertThat(ImageLabels.questions(set, 4, CELL).getFirst().id()).isNotEqualTo(qs.getFirst().id());
    }

    @Test
    void withMoreLabelsTheOtherOptionsAreTheNextThree() {
        List<Marker> six = new java.util.ArrayList<>(CELL);
        six.add(new Marker("E", 0.6, 0.6, "cytoplasm"));
        six.add(new Marker("F", 0.7, 0.7, "cell membrane"));
        LabelQuestion e = ImageLabels.questions(UUID.randomUUID(), 1, six).get(8);
        assertThat(e.letter()).isEqualTo("E");
        assertThat(e.options()).containsExactly("A", "B", "E", "F");
        assertThat(e.correct()).isEqualTo("C");
    }

    @Test
    void theDescriptionMustNotGiveAnAnswerAway() {
        assertThat(ImageLabels.altProblem("Diagram of a leaf cell with four labelled parts", CELL)).isNull();
        assertThat(ImageLabels.altProblem("A leaf cell showing the Chloroplast", CELL)).contains("chloroplast");
    }

    @Test
    void thePictureShowsLettersAndIsAPng() throws Exception {
        java.awt.image.BufferedImage source = new java.awt.image.BufferedImage(400, 300, java.awt.image.BufferedImage.TYPE_INT_RGB);
        byte[] png = LabelPicture.draw(source, CELL, true);
        java.awt.image.BufferedImage drawn = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
        assertThat(drawn.getWidth()).isEqualTo(400);
        // The disc at B is white on the black picture.
        assertThat(drawn.getRGB(200, 150 + 6) & 0xFFFFFF).isNotEqualTo(0);
        java.awt.image.BufferedImage big = new java.awt.image.BufferedImage(4000, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB);
        assertThat(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(LabelPicture.draw(big, CELL, false))).getWidth())
                .isEqualTo(1600);
    }
}
