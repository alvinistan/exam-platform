package com.leenex.exam.knowledge.autopilot;

/** Opens {@link FigureQuestions}' text helpers to tests in other packages. */
public final class FigureQuestionsForTests {

    private FigureQuestionsForTests() {
    }

    public static String firstSentence(String caption) {
        return FigureQuestions.firstSentence(caption);
    }
}
