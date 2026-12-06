package com.leenex.exam.knowledge.lessons;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Learning Phase 11 (pilot findings): the platform's output contract wins over the P01 shared prompt's own delivery
 * instructions (a preview, a JSON copy and an editorial note, files to read), and the editorial note P01 asks for has a
 * reviewer-only place that never reaches the lesson body.
 */
class LessonOutputTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> BLOCKS = List.of("heading", "paragraph");

    private static LessonOutput.Result check(String reply) {
        return LessonOutput.lessonBlocks(JSON, reply, BLOCKS, Set.of("C01-S01-K001"), Set.of("1.1.1"), "AS",
                Map.of("C01-S01-K001", "AS"), 30_000);
    }

    @Test
    void theContractOverridesThePromptsOwnDeliveryInstructions() {
        String contract = LessonOutput.contract(BLOCKS);
        assertThat(contract).contains("overrides any other instruction above", "there are no other files",
                "\"editorialNote\"", "never shown", "to students");
    }

    @Test
    void anEditorialNoteIsKeptForTheReviewerOutsideTheLesson() {
        LessonOutput.Result r = check("""
                {"blocks":[{"type":"paragraph","text":"Lenses magnify."}],"citations":["C01-S01-K001"],
                 "objectives":["1.1.1"],"editorialNote":"Covers 1.1.1 only; no figure for the drawing task."}""");
        assertThat(r.problems()).isEmpty();
        assertThat(r.output().get("editorialNote").asString()).startsWith("Covers 1.1.1 only");
        assertThat(r.output().get("doc").toString()).doesNotContain("Covers 1.1.1 only");

        // no note is fine; a blank one isn't stored
        assertThat(check("""
                {"blocks":[{"type":"paragraph","text":"x"}],"citations":["C01-S01-K001"],"objectives":[],
                 "editorialNote":"  "}""").output().has("editorialNote")).isFalse();
    }

    @Test
    void aNoteThatIsntTextOrIsTooLongFailsTheChecks() {
        assertThat(check("""
                {"blocks":[{"type":"paragraph","text":"x"}],"citations":["C01-S01-K001"],"editorialNote":{"a":1}}""")
                .problems()).extracting(LessonOutput.Check::code).contains("NOTE_INVALID");
        String longNote = "n".repeat(LessonOutput.MAX_NOTE + 1);
        assertThat(check("{\"blocks\":[{\"type\":\"paragraph\",\"text\":\"x\"}],\"citations\":[\"C01-S01-K001\"],"
                + "\"editorialNote\":\"" + longNote + "\"}").problems())
                .extracting(LessonOutput.Check::code).contains("NOTE_TOO_LONG");
    }
}
