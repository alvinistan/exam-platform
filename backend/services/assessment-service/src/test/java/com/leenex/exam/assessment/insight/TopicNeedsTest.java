package com.leenex.exam.assessment.insight;

import static org.assertj.core.api.Assertions.assertThat;

import com.leenex.exam.assessment.insight.TopicNeeds.Need;
import com.leenex.exam.assessment.insight.TopicNeeds.Students;
import com.leenex.exam.assessment.insight.TopicNeeds.Supply;
import java.util.List;
import org.junit.jupiter.api.Test;

class TopicNeedsTest {

    static Students students(int active, int evidence, int easy, int medium, int hard, int needsWork) {
        return new Students(active, evidence, easy, medium, hard, needsWork, 0, 0, 0);
    }

    @Test
    void aTopicWithoutQuestionsNeedsAFirstSet() {
        List<Need> needs = TopicNeeds.needs(students(4, 0, 0, 4, 0, 0), new Supply(0, 0, 0));
        assertThat(needs).singleElement().satisfies(n -> {
            assertThat(n.kind()).isEqualTo("NO_QUESTIONS");
            assertThat(n.difficulty()).isEqualTo("MIXED");
            assertThat(n.count()).isEqualTo(10);
        });
    }

    @Test
    void enoughQuestionsAndNoStrugglingMeansNoNeeds() {
        assertThat(TopicNeeds.needs(students(10, 10, 3, 4, 3, 1), new Supply(20, 25, 20))).isEmpty();
        assertThat(TopicNeeds.needs(students(0, 0, 0, 0, 0, 0), new Supply(1, 1, 1))).isEmpty();
    }

    @Test
    void aTopicIsOnlyWeakWithEnoughStudentsJudged() {
        // Two of two struggle: too few students to say.
        assertThat(TopicNeeds.needs(students(2, 2, 2, 0, 0, 2), new Supply(20, 20, 20))).isEmpty();
        // Three of ten (30%) struggle: weak.
        List<Need> needs = TopicNeeds.needs(students(10, 10, 3, 7, 0, 3), new Supply(20, 20, 20));
        assertThat(needs).singleElement().satisfies(n -> {
            assertThat(n.kind()).isEqualTo("WEAK_TOPIC");
            assertThat(n.difficulty()).isEqualTo("SIMPLE");
            assertThat(n.count()).isEqualTo(10);
            assertThat(n.studentsAffected()).isEqualTo(3);
            assertThat(n.why()).isEqualTo("3 of 10 students need work on this topic.");
        });
        // Two of ten (20%): not weak.
        assertThat(TopicNeeds.needs(students(10, 10, 2, 8, 0, 2), new Supply(20, 20, 20))).isEmpty();
    }

    @Test
    void levelsWithTooFewQuestionsAskForTheDifference() {
        List<Need> needs = TopicNeeds.needs(students(9, 6, 0, 6, 3, 0), new Supply(20, 12, 1));
        assertThat(needs).extracting(Need::kind, Need::difficulty, Need::count, Need::studentsAffected)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("LOW_SUPPLY", "MEDIUM", 10, 6),
                        org.assertj.core.groups.Tuple.tuple("LOW_SUPPLY", "HARD", 20, 3));
        assertThat(needs.get(1).why()).isEqualTo("3 students practise this at Hard level; there is only 1 Hard question.");
    }

    @Test
    void aWeakTopicAsksForEnoughEasyQuestionsOnce() {
        List<Need> needs = TopicNeeds.needs(students(5, 5, 4, 1, 0, 4), new Supply(2, 30, 30));
        assertThat(needs).singleElement().satisfies(n -> {
            assertThat(n.kind()).isEqualTo("WEAK_TOPIC");
            assertThat(n.count()).isEqualTo(20);
        });
    }

    @Test
    void shortfallsRoundUpToFiveAndStopAtThirty() {
        assertThat(TopicNeeds.shortfall(20)).isZero();
        assertThat(TopicNeeds.shortfall(19)).isEqualTo(5);
        assertThat(TopicNeeds.shortfall(14)).isEqualTo(10);
        assertThat(TopicNeeds.shortfall(0)).isEqualTo(20);
    }
}
