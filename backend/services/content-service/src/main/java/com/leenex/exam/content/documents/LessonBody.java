package com.leenex.exam.content.documents;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The block allowlist for lesson documents (DESIGN §3.5, contracts/lesson-blocks.json). A body is a TipTap document;
 * it is checked node by node and rebuilt from the parts that pass, so attributes, marks or node types that aren't on
 * the list never reach the database. Each block also has to be one the topic's section allows.
 *
 * <p>Node names are TipTap's: paragraph, heading, bulletList / orderedList / listItem, table / tableRow / tableHeader /
 * tableCell, horizontalRule (the "divider" block), hardBreak and text, plus the lesson nodes image, equation, callout,
 * summary, question and download.
 */
public final class LessonBody {

    public static final int MAX_BYTES = 512 * 1024;
    static final int MAX_NODES = 20_000;
    static final int MAX_DEPTH = 12;
    static final int MAX_TABLE = 20;
    static final int MAX_TEXT = 20_000;

    /** Block allowlist key of each block node; paragraphs inside lists, tables, callouts and summaries need none. */
    static final Map<String, String> BLOCK_KEYS = Map.ofEntries(
            Map.entry("paragraph", "paragraph"), Map.entry("heading", "heading"), Map.entry("bulletList", "list"),
            Map.entry("orderedList", "list"), Map.entry("table", "table"), Map.entry("image", "image"),
            Map.entry("equation", "equation"), Map.entry("callout", "callout"), Map.entry("summary", "summary"),
            Map.entry("horizontalRule", "divider"), Map.entry("question", "question"),
            Map.entry("download", "download"));

    static final Set<String> CALLOUT_TONES = Set.of("info", "tip", "warning", "misconception");
    static final Pattern IMAGE_KEY = Pattern.compile("^[a-f0-9]{32}\\.(png|jpg)$");
    static final Pattern PDF_KEY = Pattern.compile("^[a-f0-9]{32}\\.pdf$");
    private static final Pattern HREF = Pattern.compile("^(https://[^\\s<>\"]{1,2000}|mailto:[^\\s<>\"]{1,320})$");

    public record Problem(String path, String message) {
    }

    /**
     * @param body        the cleaned document
     * @param text        plain text for search and checks
     * @param imageKeys   media keys of images, in order of first use
     * @param downloadKeys media keys of downloads
     * @param problems    why it was refused; empty when the body is valid
     * @param empty       whether the document has no content yet
     */
    public record Result(ObjectNode body, String text, List<String> imageKeys, List<String> downloadKeys,
                         List<Problem> problems, boolean empty) {

        public boolean valid() {
            return problems.isEmpty();
        }

        public List<String> mediaKeys() {
            List<String> all = new ArrayList<>(imageKeys);
            all.addAll(downloadKeys);
            return all;
        }
    }

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    private final Set<String> allowed;
    private final List<Problem> problems = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();
    private final Set<String> images = new LinkedHashSet<>();
    private final Set<String> downloads = new LinkedHashSet<>();
    private int nodes;
    private boolean content;

    private LessonBody(Set<String> allowed) {
        this.allowed = allowed;
    }

    /** Checks {@code body} against the allowlist and the section's {@code allowedBlocks} (allowlist keys). */
    public static Result check(JsonNode body, Set<String> allowedBlocks) {
        LessonBody c = new LessonBody(allowedBlocks);
        ObjectNode doc = NODES.objectNode();
        doc.put("type", "doc");
        ArrayNode out = doc.putArray("content");
        if (body == null || !body.isObject() || !"doc".equals(body.path("type").asString(""))) {
            c.problem("", "The lesson must be a document.");
        } else {
            JsonNode blocks = body.path("content");
            if (!blocks.isMissingNode() && !blocks.isArray()) {
                c.problem("content", "The document's content must be a list of blocks.");
            } else {
                for (int i = 0; i < blocks.size(); i++) {
                    c.block(blocks.get(i), "content[" + i + "]", 1, true, out);
                }
            }
            if (out.isEmpty()) {
                out.add(NODES.objectNode().put("type", "paragraph"));
            }
        }
        return new Result(doc, c.text.toString().strip(), List.copyOf(c.images), List.copyOf(c.downloads),
                List.copyOf(c.problems), !c.content);
    }

    // --- blocks -----------------------------------------------------------------------------------------------------

    private void block(JsonNode node, String path, int depth, boolean topLevel, ArrayNode out) {
        if (!countNode(path, depth) || !node.isObject()) {
            if (node != null && !node.isObject()) {
                problem(path, "Each block must be an object.");
            }
            return;
        }
        String type = node.path("type").asString("");
        String key = BLOCK_KEYS.get(type);
        if (key == null) {
            problem(path, "“" + type + "” isn’t a block lessons can use.");
            return;
        }
        boolean emptyParagraph = "paragraph".equals(type) && node.path("content").isEmpty();
        boolean innerParagraph = "paragraph".equals(type) && !topLevel;
        if (!allowed.contains(key) && !emptyParagraph && !innerParagraph) {
            problem(path, "This section doesn’t use " + label(key) + ".");
            return;
        }
        switch (type) {
            case "paragraph" -> out.add(withInline(node, path, NODES.objectNode().put("type", "paragraph"), depth));
            case "heading" -> heading(node, path, depth, out);
            case "bulletList", "orderedList" -> list(node, path, depth, out);
            case "table" -> table(node, path, depth, out);
            case "image" -> image(node, path, out);
            case "equation" -> equation(node, path, out);
            case "callout", "summary" -> container(node, type, path, depth, out);
            case "horizontalRule" -> out.add(NODES.objectNode().put("type", "horizontalRule"));
            case "question" -> question(node, path, out);
            case "download" -> download(node, path, out);
            default -> problem(path, "Unknown block.");
        }
        newline();
    }

    private void heading(JsonNode node, String path, int depth, ArrayNode out) {
        JsonNode level = node.path("attrs").path("level");
        if (!level.isIntegralNumber() || level.asInt() < 2 || level.asInt() > 6) {
            problem(path, "Headings use levels 2 to 6; level 1 is the page title.");
            return;
        }
        ObjectNode h = NODES.objectNode().put("type", "heading");
        h.putObject("attrs").put("level", level.asInt());
        out.add(withInline(node, path, h, depth));
    }

    private void list(JsonNode node, String path, int depth, ArrayNode out) {
        String type = node.path("type").asString();
        ObjectNode list = NODES.objectNode().put("type", type);
        if ("orderedList".equals(type)) {
            JsonNode start = node.path("attrs").path("start");
            int s = start.isIntegralNumber() ? start.asInt() : 1;
            if (s < 1 || s > 10_000) {
                problem(path, "A numbered list starts at 1 or more.");
                return;
            }
            list.putObject("attrs").put("start", s);
        }
        ArrayNode items = list.putArray("content");
        JsonNode content = node.path("content");
        if (!content.isArray() || content.isEmpty()) {
            problem(path, "A list needs at least one item.");
            return;
        }
        for (int i = 0; i < content.size(); i++) {
            JsonNode item = content.get(i);
            String itemPath = path + ".content[" + i + "]";
            if (!countNode(itemPath, depth + 1)) {
                return;
            }
            if (!"listItem".equals(item.path("type").asString(""))) {
                problem(itemPath, "A list holds list items only.");
                continue;
            }
            ObjectNode li = NODES.objectNode().put("type", "listItem");
            ArrayNode liContent = li.putArray("content");
            JsonNode parts = item.path("content");
            if (!parts.isArray() || parts.isEmpty() || !"paragraph".equals(parts.get(0).path("type").asString(""))) {
                problem(itemPath, "A list item starts with a paragraph.");
                continue;
            }
            for (int j = 0; j < parts.size(); j++) {
                String partType = parts.get(j).path("type").asString("");
                String partPath = itemPath + ".content[" + j + "]";
                if (!"paragraph".equals(partType) && !"bulletList".equals(partType) && !"orderedList".equals(partType)) {
                    problem(partPath, "A list item holds paragraphs and lists only.");
                    continue;
                }
                block(parts.get(j), partPath, depth + 2, false, liContent);
            }
            items.add(li);
        }
        out.add(list);
    }

    private void table(JsonNode node, String path, int depth, ArrayNode out) {
        JsonNode rows = node.path("content");
        if (!rows.isArray() || rows.isEmpty()) {
            problem(path, "A table needs at least one row.");
            return;
        }
        if (rows.size() > MAX_TABLE) {
            problem(path, "A table can have at most " + MAX_TABLE + " rows.");
            return;
        }
        ObjectNode table = NODES.objectNode().put("type", "table");
        ArrayNode outRows = table.putArray("content");
        for (int r = 0; r < rows.size(); r++) {
            JsonNode row = rows.get(r);
            String rowPath = path + ".content[" + r + "]";
            if (!countNode(rowPath, depth + 1)) {
                return;
            }
            JsonNode cells = row.path("content");
            if (!"tableRow".equals(row.path("type").asString("")) || !cells.isArray() || cells.isEmpty()) {
                problem(rowPath, "A table row needs at least one cell.");
                continue;
            }
            if (cells.size() > MAX_TABLE) {
                problem(rowPath, "A table can have at most " + MAX_TABLE + " columns.");
                continue;
            }
            ObjectNode outRow = NODES.objectNode().put("type", "tableRow");
            ArrayNode outCells = outRow.putArray("content");
            for (int c = 0; c < cells.size(); c++) {
                JsonNode cell = cells.get(c);
                String cellPath = rowPath + ".content[" + c + "]";
                String cellType = cell.path("type").asString("");
                if (!countNode(cellPath, depth + 2)) {
                    return;
                }
                if (!"tableCell".equals(cellType) && !"tableHeader".equals(cellType)) {
                    problem(cellPath, "A table row holds cells only.");
                    continue;
                }
                JsonNode attrs = cell.path("attrs");
                if (attrs.path("colspan").asInt(1) != 1 || attrs.path("rowspan").asInt(1) != 1) {
                    problem(cellPath, "Merged table cells aren’t supported.");
                    continue;
                }
                ObjectNode outCell = NODES.objectNode().put("type", cellType);
                ArrayNode cellContent = outCell.putArray("content");
                JsonNode paragraphs = cell.path("content");
                for (int p = 0; p < paragraphs.size(); p++) {
                    String pPath = cellPath + ".content[" + p + "]";
                    if (!"paragraph".equals(paragraphs.get(p).path("type").asString(""))) {
                        problem(pPath, "Table cells hold text only.");
                        continue;
                    }
                    block(paragraphs.get(p), pPath, depth + 3, false, cellContent);
                }
                if (cellContent.isEmpty()) {
                    cellContent.add(NODES.objectNode().put("type", "paragraph"));
                }
                outCells.add(outCell);
                text.append(' ');
            }
            outRows.add(outRow);
        }
        out.add(table);
    }

    private void image(JsonNode node, String path, ArrayNode out) {
        JsonNode attrs = node.path("attrs");
        String key = attrs.path("mediaKey").asString("");
        String alt = attrs.path("alt").asString("").strip();
        String caption = attrs.path("caption").asString("").strip();
        if (!IMAGE_KEY.matcher(key).matches()) {
            problem(path, "Choose an image from the lesson media.");
            return;
        }
        if (alt.isEmpty() || alt.length() > 500) {
            problem(path, "Every image needs alt text (at most 500 characters).");
            return;
        }
        if (caption.length() > 1000) {
            problem(path, "A caption can be at most 1,000 characters.");
            return;
        }
        ObjectNode img = NODES.objectNode().put("type", "image");
        ObjectNode a = img.putObject("attrs");
        a.put("mediaKey", key);
        a.put("alt", alt);
        a.put("caption", caption.isEmpty() ? null : caption);
        out.add(img);
        images.add(key);
        appendText(alt + (caption.isEmpty() ? "" : " " + caption));
    }

    private void equation(JsonNode node, String path, ArrayNode out) {
        String latex = node.path("attrs").path("latex").asString("").strip();
        if (latex.isEmpty() || latex.length() > 2000) {
            problem(path, "An equation needs LaTeX (at most 2,000 characters).");
            return;
        }
        ObjectNode eq = NODES.objectNode().put("type", "equation");
        eq.putObject("attrs").put("latex", latex);
        out.add(eq);
        appendText(latex);
    }

    private void container(JsonNode node, String type, String path, int depth, ArrayNode out) {
        ObjectNode box = NODES.objectNode().put("type", type);
        if ("callout".equals(type)) {
            String tone = node.path("attrs").path("tone").asString("");
            if (!CALLOUT_TONES.contains(tone)) {
                problem(path, "A callout is info, tip, warning or misconception.");
                return;
            }
            box.putObject("attrs").put("tone", tone);
        }
        ArrayNode content = box.putArray("content");
        JsonNode parts = node.path("content");
        if (!parts.isArray() || parts.isEmpty()) {
            problem(path, "A " + type + " needs some text.");
            return;
        }
        for (int i = 0; i < parts.size(); i++) {
            String partType = parts.get(i).path("type").asString("");
            String partPath = path + ".content[" + i + "]";
            if (!"paragraph".equals(partType) && !"bulletList".equals(partType) && !"orderedList".equals(partType)) {
                problem(partPath, "A " + type + " holds paragraphs and lists only.");
                continue;
            }
            block(parts.get(i), partPath, depth + 1, false, content);
        }
        out.add(box);
    }

    private void question(JsonNode node, String path, ArrayNode out) {
        JsonNode a = node.path("attrs");
        String kind = a.path("kind").asString("");
        String prompt = a.path("prompt").asString("").strip();
        String answer = a.path("answer").asString("").strip();
        String hint = a.path("hint").asString("").strip();
        String feedback = a.path("feedback").asString("").strip();
        if (!"MCQ".equals(kind) && !"SHORT".equals(kind)) {
            problem(path, "A question is multiple choice or short answer.");
            return;
        }
        if (prompt.isEmpty() || prompt.length() > 2000 || answer.length() > 2000 || hint.length() > 2000
                || feedback.length() > 2000) {
            problem(path, "A question needs its text; each part can be at most 2,000 characters.");
            return;
        }
        ObjectNode q = NODES.objectNode().put("type", "question");
        ObjectNode attrs = q.putObject("attrs");
        attrs.put("kind", kind);
        attrs.put("prompt", prompt);
        ArrayNode options = attrs.putArray("options");
        appendText(prompt);
        if ("MCQ".equals(kind)) {
            JsonNode in = a.path("options");
            int correct = 0;
            if (!in.isArray() || in.size() < 2 || in.size() > 6) {
                problem(path, "A multiple-choice question has 2 to 6 options.");
                return;
            }
            for (JsonNode o : in) {
                String t = o.path("text").asString("").strip();
                if (t.isEmpty() || t.length() > 500) {
                    problem(path, "Each option needs text (at most 500 characters).");
                    return;
                }
                boolean isCorrect = o.path("correct").asBoolean(false);
                correct += isCorrect ? 1 : 0;
                options.add(NODES.objectNode().put("text", t).put("correct", isCorrect));
                appendText(t);
            }
            if (correct < 1) {
                problem(path, "Mark at least one option as correct.");
                return;
            }
        } else if (answer.isEmpty()) {
            problem(path, "A short-answer question needs its answer.");
            return;
        }
        attrs.put("answer", answer.isEmpty() ? null : answer);
        attrs.put("hint", hint.isEmpty() ? null : hint);
        attrs.put("feedback", feedback.isEmpty() ? null : feedback);
        out.add(q);
        appendText(answer + " " + hint + " " + feedback);
    }

    private void download(JsonNode node, String path, ArrayNode out) {
        String key = node.path("attrs").path("mediaKey").asString("");
        String label = node.path("attrs").path("label").asString("").strip();
        if (!PDF_KEY.matcher(key).matches()) {
            problem(path, "Choose a PDF from the lesson media.");
            return;
        }
        if (label.isEmpty() || label.length() > 200) {
            problem(path, "A download needs a label (at most 200 characters).");
            return;
        }
        ObjectNode d = NODES.objectNode().put("type", "download");
        d.putObject("attrs").put("mediaKey", key).put("label", label);
        out.add(d);
        downloads.add(key);
        appendText(label);
    }

    // --- inline -----------------------------------------------------------------------------------------------------

    private ObjectNode withInline(JsonNode node, String path, ObjectNode target, int depth) {
        JsonNode content = node.path("content");
        if (content.isMissingNode() || content.isNull() || content.isEmpty()) {
            return target;
        }
        if (!content.isArray()) {
            problem(path, "Text must be a list.");
            return target;
        }
        ArrayNode out = target.putArray("content");
        for (int i = 0; i < content.size(); i++) {
            JsonNode n = content.get(i);
            String p = path + ".content[" + i + "]";
            if (!countNode(p, depth + 1)) {
                return target;
            }
            String type = n.path("type").asString("");
            if ("hardBreak".equals(type)) {
                out.add(NODES.objectNode().put("type", "hardBreak"));
                text.append(' ');
                continue;
            }
            if (!"text".equals(type)) {
                problem(p, "“" + type + "” can’t be used inside text.");
                continue;
            }
            String t = n.path("text").asString("");
            if (t.isEmpty() || t.length() > MAX_TEXT) {
                problem(p, "A text run must have 1 to " + MAX_TEXT + " characters.");
                continue;
            }
            ObjectNode outText = NODES.objectNode().put("type", "text").put("text", t);
            ArrayNode marks = marks(n.path("marks"), p);
            if (!marks.isEmpty()) {
                outText.set("marks", marks);
            }
            out.add(outText);
            text.append(t);
            if (!t.isBlank()) {
                this.content = true;
            }
        }
        return target;
    }

    private ArrayNode marks(JsonNode marks, String path) {
        ArrayNode out = NODES.arrayNode();
        if (marks.isMissingNode() || marks.isNull()) {
            return out;
        }
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode m : marks) {
            String type = m.path("type").asString("");
            if (!seen.add(type)) {
                continue;
            }
            switch (type) {
                case "bold", "italic", "underline", "subscript", "superscript", "code" ->
                        out.add(NODES.objectNode().put("type", type));
                case "link" -> {
                    String href = m.path("attrs").path("href").asString("").strip();
                    if (!HREF.matcher(href).matches()) {
                        problem(path, "Links must start with https:// or mailto:.");
                        continue;
                    }
                    ObjectNode link = NODES.objectNode().put("type", "link");
                    link.putObject("attrs").put("href", href);
                    out.add(link);
                }
                default -> problem(path, "“" + type + "” formatting isn’t allowed.");
            }
        }
        return out;
    }

    // --- helpers ----------------------------------------------------------------------------------------------------

    private boolean countNode(String path, int depth) {
        if (++nodes > MAX_NODES) {
            if (nodes == MAX_NODES + 1) {
                problem(path, "This lesson is too long; split it into more topics.");
            }
            return false;
        }
        if (depth > MAX_DEPTH) {
            problem(path, "Lists are nested too deeply.");
            return false;
        }
        return true;
    }

    private void appendText(String s) {
        if (s != null && !s.isBlank()) {
            text.append(' ').append(s.strip()).append(' ');
            content = true;
        }
    }

    private void newline() {
        if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n') {
            text.append('\n');
        }
    }

    private void problem(String path, String message) {
        if (problems.size() < 50) {
            problems.add(new Problem(path, message));
        }
    }

    private static String label(String key) {
        return switch (key) {
            case "heading" -> "headings";
            case "paragraph" -> "paragraphs";
            case "list" -> "lists";
            case "table" -> "tables";
            case "image" -> "images";
            case "equation" -> "equations";
            case "callout" -> "callouts";
            case "summary" -> "summary blocks";
            case "divider" -> "dividers";
            case "question" -> "questions";
            case "download" -> "downloads";
            default -> key;
        };
    }
}
