package com.leenex.exam.knowledge.syllabus;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads and checks the outline the model returned for a syllabus. The shape is fixed by the platform, whatever the
 * prompt says. Every chapter, subtopic and outcome is looked up in the syllabus text it was given: what can't be found
 * there is kept but marked, and starts unticked in the preview, so nothing invented goes into the tree unnoticed.
 */
public final class SyllabusOutline {

    public static final int MAX_CHAPTERS = 60;
    public static final int MAX_SUBTOPICS = 40;
    public static final int MAX_OUTCOMES = 40;

    /** What the model must return; added to the system text by the platform. */
    public static final String CONTRACT = """


            ## Output format (required by the platform)
            Reply with exactly one JSON object and nothing else:
            {"chapters": [
              {"number": "1", "title": "Cell structure",
               "subtopics": [
                 {"number": "1.1", "title": "The microscope in cell studies",
                  "outcomes": ["make temporary preparations of cellular material …", "…"]}]}]}
            - "number": as printed in the syllabus. A subtopic's number starts with its chapter's number and a dot.
            - "title": as printed, without the number.
            - "outcomes": the subtopic's learning outcomes in order, each in full, without its own number or letter.""";

    public record Check(String level, String code, String message) {
    }

    public record Result(ObjectNode output, List<Check> problems, int chapters, int subtopics, int outcomes) {

        public boolean passed() {
            return problems.stream().noneMatch(p -> "ERROR".equals(p.level()));
        }
    }

    private static final Pattern CHAPTER = Pattern.compile("[0-9A-Za-z]{1,10}");
    private static final Pattern SUBTOPIC = Pattern.compile("[0-9A-Za-z]{1,10}(\\.[0-9A-Za-z]{1,10}){1,3}");
    private static final Pattern LEADING_MARK = Pattern.compile("^(\\(?[0-9]{1,3}[a-z]?[).]?|\\(?[a-z][).])\\s+");

    private SyllabusOutline() {
    }

    public static Result read(JsonMapper json, String reply, String syllabusText) {
        List<Check> problems = new ArrayList<>();
        ObjectNode out = json.createObjectNode();
        JsonNode root;
        try {
            root = json.readTree(strip(reply));
        } catch (RuntimeException e) {
            out.put("raw", cut(reply, 20_000));
            problems.add(new Check("ERROR", "NOT_JSON", "The reply isn't JSON."));
            return new Result(out, problems, 0, 0, 0);
        }
        if (!root.path("chapters").isArray() || root.path("chapters").isEmpty()) {
            out.put("raw", cut(reply, 20_000));
            problems.add(new Check("ERROR", "NO_CHAPTERS", "The reply lists no chapters."));
            return new Result(out, problems, 0, 0, 0);
        }
        String text = SyllabusText.squash(syllabusText);
        ArrayNode chapters = out.putArray("chapters");
        Set<String> seen = new HashSet<>();
        int subtopicCount = 0;
        int outcomeCount = 0;
        int found = 0;
        int items = 0;
        for (JsonNode ch : root.path("chapters")) {
            if (chapters.size() >= MAX_CHAPTERS) {
                problems.add(new Check("WARNING", "TOO_MANY", "Only the first " + MAX_CHAPTERS + " chapters are kept."));
                break;
            }
            String number = scalar(ch.path("number"));
            String title = title(scalar(ch.path("title")), number);
            if (!CHAPTER.matcher(number).matches() || title.isEmpty() || title.length() > 200 || !seen.add(number)) {
                problems.add(new Check("WARNING", "BAD_CHAPTER", "A chapter “" + cut(number + " " + title, 80)
                        + "” was left out: it needs a short number of its own and a title."));
                continue;
            }
            ObjectNode c = chapters.addObject();
            c.put("number", number);
            c.put("title", title);
            boolean chFound = text.contains(SyllabusText.squash(title));
            c.put("found", chFound);
            items++;
            found += chFound ? 1 : 0;
            ArrayNode subs = c.putArray("subtopics");
            for (JsonNode st : ch.path("subtopics")) {
                if (subs.size() >= MAX_SUBTOPICS) {
                    problems.add(new Check("WARNING", "TOO_MANY", "Chapter " + number + ": only the first "
                            + MAX_SUBTOPICS + " subtopics are kept."));
                    break;
                }
                String sn = scalar(st.path("number"));
                String stTitle = title(scalar(st.path("title")), sn);
                if (!SUBTOPIC.matcher(sn).matches() || !sn.startsWith(number + ".") || stTitle.isEmpty()
                        || stTitle.length() > 200 || !seen.add(sn)) {
                    problems.add(new Check("WARNING", "BAD_SUBTOPIC", "A subtopic “" + cut(sn + " " + stTitle, 80)
                            + "” of chapter " + number + " was left out: its number must start with " + number
                            + ". and be its own."));
                    continue;
                }
                ObjectNode s = subs.addObject();
                s.put("number", sn);
                s.put("title", stTitle);
                boolean stFound = text.contains(SyllabusText.squash(stTitle));
                s.put("found", stFound);
                items++;
                found += stFound ? 1 : 0;
                ArrayNode outcomes = s.putArray("outcomes");
                int k = 0;
                for (JsonNode o : st.path("outcomes")) {
                    if (k >= MAX_OUTCOMES) {
                        break;
                    }
                    String t = LEADING_MARK.matcher(scalar(o.isObject() ? o.path("text") : o)).replaceFirst("").strip();
                    if (t.isEmpty() || t.length() > 2000) {
                        continue;
                    }
                    k++;
                    ObjectNode on = outcomes.addObject();
                    on.put("id", sn + "." + k);
                    on.put("text", t);
                    on.put("found", text.contains(SyllabusText.squash(t)));
                }
                outcomeCount += k;
                subtopicCount++;
            }
        }
        if (chapters.isEmpty()) {
            problems.add(new Check("ERROR", "NO_CHAPTERS", "No chapter in the reply could be used."));
        } else if (found == 0) {
            problems.add(new Check("ERROR", "NOT_IN_SYLLABUS", "None of the titles appear in the syllabus pages, so"
                    + " the outline can't be trusted. Check the pages chosen."));
        } else if (found < items) {
            problems.add(new Check("WARNING", "NOT_FOUND", (items - found) + " of " + items + " titles weren't found"
                    + " word for word in the syllabus. They start unticked; check them before adding."));
        }
        return new Result(out, problems, chapters.size(), subtopicCount, outcomeCount);
    }

    /** The reply without a Markdown code fence around it. */
    static String strip(String reply) {
        String r = reply == null ? "" : reply.strip();
        if (r.startsWith("```")) {
            r = r.replaceFirst("^```[a-zA-Z]*\\s*", "");
            int end = r.lastIndexOf("```");
            if (end >= 0) {
                r = r.substring(0, end);
            }
        }
        return r.strip();
    }

    private static String scalar(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode() || n.isContainer() ? ""
                : n.isNumber() ? n.asString().replaceFirst("\\.0$", "") : n.asString("").strip();
    }

    /** The title without the number when the model repeated it ("1.1 The microscope" → "The microscope"). */
    private static String title(String title, String number) {
        String t = title.replaceAll("\\s+", " ").strip();
        if (!number.isEmpty() && t.startsWith(number + " ")) {
            t = t.substring(number.length()).strip();
        } else if (!number.isEmpty() && t.startsWith(number + ". ")) {
            t = t.substring(number.length() + 1).strip();
        }
        return t;
    }

    private static String cut(String s, int max) {
        return s == null ? "" : s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
