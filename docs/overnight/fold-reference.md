# Fold reference notes (taken on the Pixel during the overnight session)

Digits were masked when these were recorded. Detailed earlier notes: finance-app-audit/04-ui-ux-atlas.md.

| Feature | Fold screen opened | What it shows | What we take from it |
|---|---|---|---|
| Home | Home tab | Widgets stacked in one column: net worth card with a line chart and period label, bank account card, Bills widget with a month block, "Spending Summary" widget with a month label and an empty line ("No spendings yet!") when there is nothing | A prominent chart first with its period printed; one widget per question; empty widgets say so in place |
| Transactions | Transactions tab | Sticky month header with a count; two-line cards: payee (or "Received from?") and timestamp on line one, signed amount and tag chip on line two | Keep the two-line card; add logos, which Fold does not show on these rows |
| Portfolio | Investments tab | Total value header; per asset class a card with value, invested, returns, absolute %, XIRR; a floating "REFRESHED N HOURS AGO" pill | Value / invested / returns block; freshness always visible |
| Bills | Bills tab → Recurring | Empty-state headline, "Add a recurring transaction", then suggestion cards built from past payments, each with ADD and IGNORE; no reason given | Suggestions with Add / Ignore, plus the reason Fold omits |

Not observable in Fold: upcoming, overdue and paid bill states (no bill is set up in this Fold account, and creating one there would change the owner's data). Those states were designed from the requirements instead.
