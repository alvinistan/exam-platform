package com.leenex.exam.knowledge.documents;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Finds the parts of a book that aren't teaching text, by their title, so reading can leave them out of the topics,
 * the search index and the evidence questions are written from. An admin can still approve any of them.
 * <ul>
 *   <li>{@code FRONT_BACK_MATTER}: contents, preface, index, glossary, references, appendices, answer keys …</li>
 *   <li>{@code CHAPTER_EXTRAS}: a chapter's outline, key terms, summary, and its own review or practice questions
 *       (writing from those would copy the book's questions).</li>
 * </ul>
 */
public final class SectionRoles {

    public enum Skip {
        FRONT_BACK_MATTER, CHAPTER_EXTRAS
    }

    private static final Pattern NUMBERING = Pattern.compile("^(?:(?:chapter|unit|part|section|appendix)\\s+)?[\\dIVXLC]+(?:\\.\\d+)*[.:)]?\\s+",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern FRONT_BACK = Pattern.compile("""
            (table\\s+of\\s+)?contents|preface|foreword|introduction\\s+to\\s+the\\s+(book|series)|about\\s+(this\\s+book|the\\s+authors?|openstax.*)\
            |acknowledge?ments?|dedication|copyright.*|index|glossary|references|bibliography|further\\s+reading\
            |appendix(\\s+.*)?|answer\\s+keys?|answers(\\s+to\\s+.*)?|solutions(\\s+to\\s+.*)?|credits|image\\s+credits""",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern EXTRAS = Pattern.compile("""
            chapter\\s+(outline|summary|review|objectives)|outline|learning\\s+(objectives|outcomes)|key\\s+(terms|concepts|words|points)\
            |summary|review\\s+questions|critical\\s+thinking(\\s+questions)?|visual\\s+connection\\s+questions|test\\s+prep.*\
            |exercises|problems|practice(\\s+questions|\\s+problems)?|self[-\\s]check.*|check\\s+your\\s+understanding\
            |end[-\\s]of[-\\s]chapter.*|questions|multiple[-\\s]choice\\s+questions|science\\s+practice.*""", Pattern.CASE_INSENSITIVE);

    private SectionRoles() {
    }

    /** Why a section with this title should be left out, or null when it is teaching text. */
    public static Skip classify(String title) {
        if (title == null) {
            return null;
        }
        String t = title.strip().replaceAll("\\s+", " ");
        String bare = NUMBERING.matcher(t).replaceFirst("").strip().toLowerCase(Locale.ROOT);
        if (FRONT_BACK.matcher(t.toLowerCase(Locale.ROOT)).matches() || FRONT_BACK.matcher(bare).matches()) {
            return Skip.FRONT_BACK_MATTER;
        }
        if (EXTRAS.matcher(bare).matches()) {
            return Skip.CHAPTER_EXTRAS;
        }
        return null;
    }
}
