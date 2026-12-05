package com.leenex.exam.assessment.insight;

import com.leenex.exam.assessment.progress.TopicLevels;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Which topics of an exam need more questions (AI extension Phase 11), as plain, documented rules. Deterministic and
 * easy to test: the same numbers always give the same needs. No AI decides this.
 *
 * <ul>
 *   <li><b>NO_QUESTIONS</b>: the topic has no published questions. Write a mixed set of {@value #FIRST_SET}.</li>
 *   <li><b>WEAK_TOPIC</b>: at least {@value #MIN_STUDENTS} students have enough answers to judge
 *       ({@link TopicLevels#MIN_EVIDENCE}), and {@value #WEAK_SHARE_PCT}% or more of them need work on it (recent
 *       accuracy below {@link TopicLevels#WEAK_PCT}%). Write Easy questions with clear explanations, to rebuild the
 *       basics.</li>
 *   <li><b>LOW_SUPPLY</b>: students practise the topic at a level (Easy, Medium or Hard), but fewer than
 *       {@value #TARGET_PER_DIFFICULTY} published questions have that level's main difficulty, so they soon see repeats
 *       or questions at the wrong level. Write the difference, rounded up to 5, at most {@value #MAX_SUGGESTED}.
 *       Students without enough answers yet count at the starting level (Medium).</li>
 * </ul>
 */
public final class TopicNeeds {

    public static final int MIN_STUDENTS = 3;
    public static final int WEAK_SHARE_PCT = 30;
    public static final int TARGET_PER_DIFFICULTY = 20;
    public static final int MAX_SUGGESTED = 30;
    public static final int FIRST_SET = 10;
    public static final int WEAK_SET = 10;

    /** Published Main-bank questions of a topic, by difficulty. */
    public record Supply(int simple, int medium, int hard) {

        public int of(String difficulty) {
            return switch (difficulty) {
                case "SIMPLE" -> simple;
                case "HARD" -> hard;
                default -> medium;
            };
        }

        public int total() {
            return simple + medium + hard;
        }
    }

    /**
     * Students of a topic. {@code active}: answered at least one of its questions; {@code withEvidence}: enough answers
     * to judge; {@code atEasy}/{@code atMedium}/{@code atHard}: their levels (those without evidence are at Medium);
     * {@code needsWork}/{@code strong}: status among those with evidence.
     */
    public record Students(int active, int withEvidence, int atEasy, int atMedium, int atHard, int needsWork, int strong,
                           int answered, int correct) {

        public int accuracy() {
            return answered == 0 ? 0 : Math.round(100f * correct / answered);
        }

        int atLevel(int level) {
            return level == 1 ? atEasy : level == 3 ? atHard : atMedium;
        }
    }

    /** What to write: {@code difficulty} SIMPLE, MEDIUM, HARD or MIXED; {@code studentsAffected} orders the list. */
    public record Need(String kind, String difficulty, int count, int studentsAffected, String why) {
    }

    private static final Map<Integer, String> MAIN_DIFFICULTY = Map.of(1, "SIMPLE", 2, "MEDIUM", 3, "HARD");

    private TopicNeeds() {
    }

    public static List<Need> needs(Students s, Supply supply) {
        if (supply.total() == 0) {
            return List.of(new Need("NO_QUESTIONS", "MIXED", FIRST_SET, s.active(),
                    "There are no published questions on this topic yet."));
        }
        List<Need> needs = new ArrayList<>();
        boolean weak = s.withEvidence() >= MIN_STUDENTS && s.needsWork() * 100 >= WEAK_SHARE_PCT * s.withEvidence();
        int easyShortfall = shortfall(supply.simple());
        if (weak) {
            needs.add(new Need("WEAK_TOPIC", "SIMPLE", Math.max(WEAK_SET, easyShortfall), s.needsWork(),
                    s.needsWork() + " of " + s.withEvidence() + " students need work on this topic."));
        }
        for (int level = TopicLevels.MIN_LEVEL; level <= TopicLevels.MAX_LEVEL; level++) {
            String difficulty = MAIN_DIFFICULTY.get(level);
            int users = s.atLevel(level);
            int missing = shortfall(supply.of(difficulty));
            if (users == 0 || missing == 0 || (weak && level == 1)) {
                continue;
            }
            String label = TopicLevels.label(level);
            needs.add(new Need("LOW_SUPPLY", difficulty, missing, users,
                    users + (users == 1 ? " student practises" : " students practise") + " this at " + label
                            + " level; there " + (supply.of(difficulty) == 1 ? "is" : "are") + " only "
                            + supply.of(difficulty) + " " + label + " " + (supply.of(difficulty) == 1 ? "question" : "questions")
                            + "."));
        }
        needs.sort((a, b) -> Integer.compare(b.studentsAffected(), a.studentsAffected()));
        return List.copyOf(needs);
    }

    /** Questions to add to reach the target, rounded up to 5 and at most {@value #MAX_SUGGESTED}; 0 when enough. */
    static int shortfall(int have) {
        int missing = TARGET_PER_DIFFICULTY - have;
        if (missing <= 0) {
            return 0;
        }
        return Math.min(MAX_SUGGESTED, (missing + 4) / 5 * 5);
    }
}
