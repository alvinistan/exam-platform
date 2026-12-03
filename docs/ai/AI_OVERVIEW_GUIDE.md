# AI overview guide

**Admin → AI overview** shows what the AI layer costs and whether its work is running. Nothing on it changes a
setting; use **AI settings** for budgets and models.

## What you see

- **Warnings** at the top: spending at 80% of a budget (amber) or at 100% (red; paid calls are blocked until the
  next day or month), many failed calls, or stuck or failed jobs.
- **This month** and **Today:** money spent against the budget, in US dollars. Days and months are UTC.
- **Saved by the cache:** what repeated search vectors would have cost. When a new edition of a book repeats
  chapters, only the changed text is paid for.
- **Spending per day:** pick 7, 30 or 90 days. Point at a bar, or tab to it, to read the day; **Show as a table**
  lists every day.
- **By task** and **By model:** calls, failures, blocked calls, tokens, cost and average time.
- **Background jobs:** for the last 7 days, how many are waiting, running, stuck, done or failed. **Try again** on a
  recent failure puts it back in the queue.
- **Waiting for you:** materials to approve, drafts to check, decide or send, and labels to approve, with links.

The page refreshes every minute.

## Good to know

- Writing questions and answer checks are never taken from the cache: every request gets a fresh answer.
- Usage records are kept for 400 days, and cache entries unused for 180 days are removed. Budgets count only the
  current day and month, so cleanup never changes them.
- With no AI keys or a $0 budget, paid calls are blocked and the overview shows them as blocked, costing nothing.
