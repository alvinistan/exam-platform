# Importing externally prepared learning articles

In Admin → Learning → Content Studio, open a topic and start or edit a draft. Choose **Import article** in the formatting toolbar.

1. Choose a .json file or paste the native TipTap document JSON. Choose **Load sample format** to see a working example.
2. Choose **Validate and preview**. The importer checks the section's allowed blocks, the editor schema, required question fields, size/nesting limits, safe links and the media references.
3. Check the student preview. Click the question title, Hint and Show answer (or Check answer for an MCQ).
4. **Append to draft** is the default. To replace the current draft instead, explicitly select the replacement checkbox and confirm. The existing published version is not changed.
5. Save and review the draft through the ordinary workflow. Server validation is authoritative; warnings or errors from it still need to be addressed. Import never implies scientific approval or publication.

## Native format

The input is one JSON object with `type: "doc"` and a `content` array. It uses the same native blocks as `contracts/lesson-blocks.json` (the editor names are TipTap node types, e.g. `bulletList` for list). The importer does not accept standalone HTML, Markdown code fences, scripts, or arbitrary content attributes.

Example:

```json
{
  "type": "doc",
  "content": [
    {
      "type": "heading",
      "attrs": { "level": 2 },
      "content": [{ "type": "text", "text": "Water" }]
    },
    {
      "type": "paragraph",
      "content": [{ "type": "text", "text": "Water is a polar molecule." }]
    },
    {
      "type": "question",
      "attrs": {
        "kind": "SHORT",
        "prompt": "Why is water polar despite having no net charge?",
        "options": [],
        "hint": "Consider the distribution of electrons.",
        "answer": "Oxygen attracts the shared electrons more strongly than hydrogen, and the bent shape gives an uneven charge distribution.",
        "feedback": "Polarity does not require a net electric charge."
      }
    }
  ]
}
```

For MCQs use kind MCQ, 2–6 options of the form `{"text":"Option","correct":false}`, and at least one correct flag. Hint, answer explanation and feedback can be included separately. The answer explanation and feedback appear after checking an MCQ.

Media must be registered beforehand in the chosen category's Learning media library. Refer to its actual media key (32 lowercase hex digits plus .png, .jpg or .pdf), not the original filename. For images set `attrs.mediaKey`, `attrs.alt`, and optional `attrs.caption`; for downloads use `attrs.mediaKey` and `attrs.label`. The importer retrieves existing keys and checks their category/type. It does not upload a ZIP, parse embedded images, or resolve arbitrary filenames. Rights and review gates still apply. Asset upload and mapping for external article packages are separate future work.

## Release scope

This is a draft-editor feature only. It does not change the database schema, the question bank, AI generation, historical lesson versions or publication rules. External P01/P02 interchange files may need conversion to this native format before being loaded. Existing paragraph-only lessons are not changed automatically. Import a single approved article in staging first, check figure registration and mobile/keyboard interaction, and publish the revised version only after review.

## Test plan

The web suite includes parser tests for allowed blocks, question structure, media keys, unsafe links, unsupported nodes, depth and size limits; Content Studio tests preview and draft-only append with native questions; lesson tests exercise collapsible question titles. Run the repository web lint, typecheck, tests and build before merging.

