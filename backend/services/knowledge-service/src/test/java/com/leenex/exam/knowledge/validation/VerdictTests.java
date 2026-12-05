package com.leenex.exam.knowledge.validation;

import static org.assertj.core.api.Assertions.assertThat;

import com.leenex.exam.knowledge.generation.GenerationStore;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The fixed rules that turn a checker's reply into a status (no AI, no database). */
class VerdictTests {

    private static final JsonMapper JSON = JsonMapper.shared();
    private static final String PAGES = "Photosynthesis takes place in the chloroplast of leaf cells. Oxygen is released.";

    private static Verdict.Reply reply(String answer, Boolean supported, String quote, String confidence, String... codes) {
        return new Verdict.Reply(answer, supported, quote, confidence,
                java.util.Arrays.stream(codes).map(c -> new GenerationStore.Issue(c, "note")).toList());
    }

    @Test
    void agreementWithProofInThePagesIsAPass() {
        Verdict.Result r = Verdict.decide("B", reply("B", true, "takes place in the chloroplast", "HIGH"), PAGES, List.of());
        assertThat(r.status()).isEqualTo("PASS");
        assertThat(r.agrees()).isTrue();
        assertThat(r.quoteFound()).isTrue();
        assertThat(r.reasons()).isEmpty();
    }

    @Test
    void aDifferentAnswerNeedsAPerson() {
        Verdict.Result r = Verdict.decide("B", reply("C", true, "takes place in the chloroplast", "HIGH"), PAGES, List.of());
        assertThat(r.status()).isEqualTo("NEEDS_REVIEW");
        assertThat(r.agrees()).isFalse();
        assertThat(r.reasons()).containsExactly("The checker chose C; the question says B.");
    }

    @Test
    void aSeriousProblemFailsEvenWhenTheAnswersAgree() {
        Verdict.Result r = Verdict.decide("B", reply("B", true, "takes place in the chloroplast", "HIGH",
                "MORE_THAN_ONE_CORRECT", "UNCLEAR_WORDING"), PAGES, List.of());
        assertThat(r.status()).isEqualTo("FAIL");
        assertThat(r.reasons()).containsExactly("The checker says more than one option is correct.");
    }

    @Test
    void noAnswerOrNoProofIsNotEnoughEvidence() {
        assertThat(Verdict.decide("B", reply(null, false, null, "LOW"), PAGES, List.of()).status())
                .isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(Verdict.decide("B", reply("B", false, null, "HIGH"), PAGES, List.of()).status())
                .isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat(Verdict.decide("B", reply("B", true, null, "HIGH", "NOT_IN_EVIDENCE"), PAGES, List.of()).status())
                .isEqualTo("INSUFFICIENT_EVIDENCE");
    }

    @Test
    void remarksMakeAPassWithWarnings() {
        Verdict.Result made = Verdict.decide("B", reply("B", true, "the mitochondria makes energy", "LOW", "WEAK_OPTIONS"),
                PAGES, List.of("Some words aren't in the cited evidence."));
        assertThat(made.status()).isEqualTo("PASS_WITH_WARNINGS");
        assertThat(made.quoteFound()).isFalse();
        assertThat(made.reasons()).containsExactly("The checker's proof isn't word for word in the cited pages.",
                "The checker wasn't sure.", "The checker says a wrong option is too obviously wrong.",
                "The writing checks left a warning.");
    }

    @Test
    void theProofMustReallyBeInThePages() {
        assertThat(Verdict.found("TAKES place in the  chloroplast!", PAGES)).isTrue();
        assertThat(Verdict.found("Photosynthesis takes place … leaf cells", PAGES)).isTrue();
        assertThat(Verdict.found("chloroplast", PAGES)).as("too short to prove anything").isFalse();
        assertThat(Verdict.found("takes place in the nucleus", PAGES)).isFalse();
        assertThat(Verdict.found("place in the chloro", PAGES)).as("whole words only").isFalse();
    }

    @Test
    void repliesAreReadSafely() {
        Verdict.Reply r = Verdict.parse(JSON, """
                ```json
                {"answer": " b ", "supported": true, "quote": "x y z", "confidence": "high",
                 "issues": [{"code": "made_up", "note": "hm"}, {"code": "UNCLEAR_WORDING", "note": "two readings"}]}
                ```""", 4);
        assertThat(r.answer()).isEqualTo("B");
        assertThat(r.confidence()).isEqualTo("HIGH");
        assertThat(r.issues()).extracting(GenerationStore.Issue::code).containsExactly("OTHER", "UNCLEAR_WORDING");
        assertThat(Verdict.parse(JSON, "{\"answer\": \"E\"}", 4).answer()).as("no option E").isNull();
        assertThat(Verdict.parse(JSON, "{\"answer\": null}", 4).answer()).isNull();
        assertThat(Verdict.parse(JSON, "I think it's B", 4)).isNull();
        assertThat(Verdict.parse(JSON, "{\"verdict\": \"fine\"}", 4)).isNull();
    }
}
