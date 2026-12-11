package com.leenex.exam.knowledge.prompts;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The only names a prompt may use, as {@code {{name}}} (ADR-022 §4). Values are filled from data the server already
 * checked; a prompt can't ask for anything else. Rendering is plain substitution: no expressions, no loops, no
 * includes, and a value is never rendered a second time.
 */
public final class PromptVariables {

    public record Variable(String name, String description) {
    }

    public static final List<Variable> ALL = List.of(
            new Variable("subject_title", "The subject the subtopic is in"),
            new Variable("chapter_id", "The chapter's canonical id, for example C01"),
            new Variable("chapter_title", "The chapter's title"),
            new Variable("subtopic_id", "The subtopic's canonical id, for example C01-S02"),
            new Variable("subtopic_title", "The subtopic's title"),
            new Variable("section_name", "The section's name in this subtopic"),
            new Variable("topic_title", "The section topic being written"),
            new Variable("topic_description", "That topic's description"),
            new Variable("qualification", "AS or A Level, when the request names one"),
            new Variable("brief", "This prompt's brief for the subtopic (for example a P01 page prompt)"),
            new Variable("objectives", "The syllabus objectives of the subtopic's knowledge records"),
            new Variable("level_limits", "What the qualification level allows (AS leaves out A Level content)"),
            new Variable("evidence", "The approved knowledge, quoted in <evidence> blocks (added when a lesson is generated)"),
            new Variable("material_title", "Syllabus prompt only: the syllabus's title in the Material Library"),
            new Variable("instructions", "Syllabus prompt only: what the admin typed when starting (for example which chapters)"),
            new Variable("syllabus", "Syllabus prompt only: the text of the syllabus pages chosen"));

    private static final Set<String> NAMES = Set.copyOf(ALL.stream().map(Variable::name).toList());
    private static final Pattern USE = Pattern.compile("\\{\\{\\s*([^{}]*?)\\s*}}");

    private PromptVariables() {
    }

    /** The variables the texts use, in first-use order. */
    public static List<String> used(String... texts) {
        Set<String> used = new LinkedHashSet<>();
        for (String t : texts) {
            if (t == null) {
                continue;
            }
            Matcher m = USE.matcher(t);
            while (m.find()) {
                used.add(m.group(1));
            }
        }
        return List.copyOf(used);
    }

    /** Names used that aren't on the list. */
    public static List<String> unknown(String... texts) {
        List<String> unknown = new ArrayList<>();
        for (String name : used(texts)) {
            if (!NAMES.contains(name)) {
                unknown.add(name);
            }
        }
        return unknown;
    }

    /** Replaces each {{name}} with its value; a name without a value becomes an empty string. */
    public static String render(String text, Map<String, String> values) {
        if (text == null) {
            return null;
        }
        Matcher m = USE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = values.get(m.group(1));
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(out);
        return out.toString();
    }
}
