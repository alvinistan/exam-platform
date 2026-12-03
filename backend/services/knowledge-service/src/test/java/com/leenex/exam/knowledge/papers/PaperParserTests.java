package com.leenex.exam.knowledge.papers;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Reading MCQs and mark schemes from page text, without AI. */
class PaperParserTests {

    private static PaperParser.Result parse(String... pages) {
        List<PaperParser.Page> list = new java.util.ArrayList<>();
        for (int i = 0; i < pages.length; i++) {
            list.add(new PaperParser.Page(i + 1, pages[i]));
        }
        return PaperParser.parse(list);
    }

    @Test
    void numberedOptionsOnTheirOwnLinesOrOnOneLine() {
        PaperParser.Result r = parse("""
                Answer all questions.
                1. Which of the following is a function of
                the cell membrane?
                (1) making proteins
                (2) controlling what enters the cell
                (3) releasing energy
                (4) storing water
                2. A trolley of mass 2 kg moves at 3 m s-1. What is its momentum?
                (1) 1.5 kg m s-1 (2) 5 kg m s-1 (3) 6 kg m s-1 (4) 9 kg m s-1
                - 2 -""");
        assertThat(r.questions()).hasSize(2);
        PaperParser.Found q1 = r.questions().get(0);
        assertThat(q1.number()).isEqualTo(1);
        assertThat(q1.question()).isEqualTo("Which of the following is a function of\nthe cell membrane?");
        assertThat(q1.options()).containsExactly("making proteins", "controlling what enters the cell", "releasing energy",
                "storing water");
        assertThat(q1.warnings()).isEmpty();
        PaperParser.Found q2 = r.questions().get(1);
        assertThat(q2.question()).contains("2 kg");
        assertThat(q2.options()).containsExactly("1.5 kg m s-1", "5 kg m s-1", "6 kg m s-1", "9 kg m s-1");
        assertThat(r.missing()).isEmpty();
    }

    @Test
    void letteredOptionsAndAQuestionLineStartingWithA() {
        PaperParser.Result r = parse("""
                1 Which structure is found in plant cells but not in animal cells?
                A cell membrane
                B cell wall
                C mitochondrion
                D ribosome
                2 The diagram shows a leaf
                A student tests it for starch. Which colour is seen?
                A  blue-black
                B  brown
                C  orange
                D  red""", """
                4 Which gas is released by photosynthesis?
                A carbon dioxide
                B oxygen
                C nitrogen
                D methane""");
        assertThat(r.questions()).extracting(PaperParser.Found::number).containsExactly(1, 2, 4);
        assertThat(r.questions().get(0).options()).containsExactly("cell membrane", "cell wall", "mitochondrion", "ribosome");
        PaperParser.Found q2 = r.questions().get(1);
        assertThat(q2.question()).isEqualTo("The diagram shows a leaf\nA student tests it for starch. Which colour is seen?");
        assertThat(q2.options()).hasSize(4);
        assertThat(q2.needsFigure()).isTrue();
        assertThat(r.questions().get(2).pageFrom()).isEqualTo(2);
        assertThat(r.missing()).containsExactly(3);
    }

    @Test
    void anOptionGivenOnlyAsAPictureIsFlagged() {
        PaperParser.Result r = parse("""
                1. Which graph shows uniform acceleration?
                (1)
                (2)
                (3)
                (4)""");
        PaperParser.Found q = r.questions().getFirst();
        assertThat(q.options()).hasSize(4).allMatch(String::isEmpty);
        assertThat(q.needsFigure()).isTrue();
        assertThat(q.warnings()).contains("An option has no text; it may be a picture.");
    }

    @Test
    void numbersInsideAQuestionDoNotStartANewOne() {
        PaperParser.Result r = parse("""
                1. Consider these steps:
                3 Heat the water.
                2 Add salt.
                Which order is right?
                (1) P (2) Q (3) R (4) S
                2. Next question here?
                (1) a (2) b (3) c (4) d""");
        assertThat(r.questions()).extracting(PaperParser.Found::number).containsExactly(1, 2);
        assertThat(r.questions().getFirst().question()).contains("Heat the water").contains("Add salt");
    }

    @Test
    void markSchemeAnswersInSeveralLayouts() {
        Map<Integer, String> a = PaperParser.answers(List.of(new PaperParser.Page(1, """
                G.C.E. (O/L) Examination 2024 Science Marking Scheme
                1. (2)   2. (4)   3 - 1
                Q4 B
                5) C, 6 D""")));
        assertThat(a).containsExactly(Map.entry(1, "B"), Map.entry(2, "D"), Map.entry(3, "A"), Map.entry(4, "B"),
                Map.entry(5, "C"), Map.entry(6, "D"));
    }
}
