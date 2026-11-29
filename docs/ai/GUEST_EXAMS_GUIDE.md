# Guest exams: admin guide

Guests are people who haven't signed in. You can let them try an exam so they see how the site works before they
create an account.

## 1. What guests get

- Only exams you **open to guests**.
- Only that exam's **Free Public bank** questions. They never see a Main bank (paid) question.
- A **visit** of 2 hours with **3 attempts**, each up to **20 questions** or **30 minutes**. All exam types you turned
  on for the exam work the same as for students.
- Their result and answer review, with an invitation to sign in. Results aren't saved to an account, never count
  towards a student's free attempts or progress, and are deleted after 7 days.

## 2. Open an exam to guests

1. Put some questions in the **Free Public bank** for the exam's topics: in the question bank (create them there, or
   move questions with **Change bank**), or choose **Free Public** when sending AI questions.
2. **Admin → Exams → open the exam → step 5 (Publish)**. In **Guests (no sign-in)** press **Open to guests**.
3. The card shows how many Free Public questions the exam has. If it says "Guests can't start it yet", add some.
4. The exam must be published. On its page, signed-out visitors now see **Try it free, no sign-in**.

**Close to guests** turns it off at once. Visits already started can still read their results.

## 3. Limits and privacy

- Nothing about the guest's device or internet address is stored. The visit is a random key kept in their browser.
- Starting visits and attempts is limited per internet address, so one person can't start hundreds of visits.
- The limits can be changed in the server's `.env` (see `DEPLOYMENT_PHASE_10.md`).

## 4. If it goes wrong

| What a guest sees | Why |
|---|---|
| "Sign in to take this exam" | The exam isn't open to guests |
| "There are no free questions for guests on these topics yet" | No Free Public questions in the topics they chose |
| "You've used this visit's guest attempts" | 3 attempts used, or the 2 hours are over. Signing in gives the normal free attempts |
| "Too many requests" | Many visits from one address in a short time. Wait a minute |
