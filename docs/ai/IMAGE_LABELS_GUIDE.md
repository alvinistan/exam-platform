# Labelled diagrams: admin guide

Turn a diagram into questions in a few minutes. The answers come from your own labels, so no AI is used and they
are always right.

## 1. Label a diagram

1. **Admin → Categories → open a category → Image library.** Upload the diagram if it isn't there (PNG, JPEG or
   WebP).
2. Press **Label** under the picture.
3. **Click the picture** where a part is: a letter appears (A, then B, and so on).
   - Drag a letter to move it, or select it and use the arrow keys (hold Shift for bigger steps).
   - Delete (or the bin button) removes it.
4. In **Labels**, type the **name** of each part, for example "chloroplast".
5. Check the **description for screen readers**. It is read out with the picture, so it must not name any labelled
   part (the page refuses one that does).
6. **Save**. Every save is kept as a new revision; older ones never change. See them under **History**.

## 2. Approve

Questions need **at least 4 named parts**, each with a different name. When the labels are ready, check every letter
points to the right part and press **Approve revision N**. Only the approved revision makes questions. If you change
the labels later, save and approve again.

## 3. Make and send the questions

Each named part gives two questions:

| Kind | Example | Options |
|---|---|---|
| Which letter shows …? (Easy) | In the diagram, which letter shows the chloroplast? | Four letters |
| What is the part labelled …? (Medium) | In the diagram, what is the part labelled B? | Four names |

The wrong options are other parts of the same diagram. Students see the picture with **letters only**.

Under **Questions from revision N**: open the list to read them, choose the **exam topic** and the **bank** (Main or
Free Public), choose which kinds, and press **Send**. They arrive in the question bank as drafts, tagged
"image labels", and wait in **Review AI questions** like AI-written ones. A person approves them; an administrator
publishes them. Sending again never makes a question twice.

## 4. Good to know

- Labels belong to one version of the picture. If you upload a new version, label it again.
- Unnamed letters stay on the picture but are never an answer.
- If sending says it isn't set up, the server needs `KNOWLEDGE_SERVICE_CLIENT_SECRET` (Phase 9).
- AI-written questions about pictures are not built yet; they would need a vision model and API keys.
