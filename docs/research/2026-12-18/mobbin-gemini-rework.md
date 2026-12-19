# Mobbin references for the full rework (18 Dec 2026, night)

Gathered on Mobbin (free tier, through the owner's Chrome). The owner asked that Gemini be the main reference and that
references not come from finance apps only. Free tier shows every screen of Google Gemini (iOS, 254 screens) and four highlight
screens of most other apps. Gemini for Android is not on Mobbin; its iOS screens use the same language, read here with Material 3
Expressive for the Android details.

## Google Gemini (iOS) — the main reference

**Light and state**
- At rest the page is near-white with a pale blue haze rising from the bottom, behind the composer. No edges, one hue family.
- After sending, the haze floods the whole page and shifts hue (blue, then green) while the answer is being written; when the answer
  lands the page settles back to near-white. The aurora says *working*; the resting haze says *you can ask*.
- Onboarding pages put the same haze under the bottom third, with white pill buttons standing on it.

**Type**
- Titles are large and **regular weight**, centred under the four-point sparkle ("Where should we start?", "Meet Gemini, your
  personal AI assistant"). The size carries the hierarchy, not boldness.
- Body text is plain, generous line height; headings inside answers are medium weight, a step up in size.

**Chrome**
- No top bar: three floating circular buttons (menu, new chat, avatar) on the page, the model name centred with a small chevron.
- The composer is a floating pill (about 28 dp radius) with `+`, placeholder, mic, and a tinted circular Live button; it lifts
  with the keyboard and carries the haze behind it.
- Toasts float as pills above the composer ("Text copied"; "Creating document…" becoming "New document created · Open").

**Content**
- Suggestions are a plain list of rows with outline icons, sitting just above the composer: no cards.
- The answer is text on the page, no bubble; the question is a grey pill at the trailing edge.
- Under an answer, one row of small muted icon buttons (copy, share, read aloud, thumbs) and a one-line caption.
- Lists of things (Gems) are rows with pastel round icon tiles, a title, and a one-line description.
- Settings are grouped rounded containers with small grey section labels and chevrons.

**Surfaces and selection**
- Sheets rise with a 28 dp top radius, a grabber, and a close button in a circle; selection inside them is tonal chips (light
  blue fill when chosen) that wrap.
- Overflow menus are floating rounded popovers with an icon per item.
- Onboarding progress is short segments at the top; choices are wrapped outline chips that fill tonal when chosen.
- A moment of delight is kept for one place: the welcome screen's scattered coloured sparkles.

## Other apps (supporting)

- **Monarch** (budgeting): the month's cash flow told as a story, one page per idea with step dots ("July's cash flow": income,
  expenses, savings as proportional coloured bands); "Account synced" celebrated once, with confetti.
- **Revolut**: a saturated gradient header, the balance centred, four round action buttons, transactions in a card. Passbook's Home
  was very close to this; the rework moves away from it.
- **Lightyear** (investing): the figure top-left in the accent colour, a stepped line chart, range chips under it, tonal pill
  actions (Deposit, Convert, Withdraw); an AI search box that glows softly.
- **Things 3**: onboarding as small cards that point at the real interface; calm, grey ground, one blue.
- From the earlier session (`mobbin-notes.md`): Linear's one glyph family whose fill is progress, dense rows with no cards, floating
  popovers; Airbnb's stat trio with hairlines and floating trust pill; N26's plain-language verification row.

## What Passbook takes

1. **The aurora is state.** It is always present and slowly moving on every page; while a sync runs it changes character (it
   floods further down the page, brightens, and cycles hue) so syncing is unmistakable, and settles when done.
2. **Size over weight.** Page titles and large figures in regular or medium weight at large sizes, as Gemini sets its titles.
3. **Floating chrome.** Circular translucent buttons on the page instead of a top bar; the slim bar on scroll is translucent.
4. **Pills and tonal fills.** Primary actions are pills; choices are tonal chips; toasts are floating pills.
5. **Rows, not cards, for lists of things.** Cards only where figures are compared; lists sit on grouped rounded containers like
   Gemini's settings.
6. **Sheets as in Gemini.** 28 dp top radius, grabber, a close button in a circle.
7. **One moment of delight.** A sync that finishes cleanly is marked once (sparkles), and never again on that screen until the
   next sync.
