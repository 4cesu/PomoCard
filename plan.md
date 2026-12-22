# Pomocard: plan

The single source of truth for this app. If code and this file disagree, this file wins.
To change a decision, edit this file first, then the code.

Status: **plan approved 2026-12-22. Look approved. Phases 0 to 6 built, with a few checks open. Phase 7 (account) is next and needs the user.**
Written 2026-12-22.

## 1. What it is

An Android app that turns your own files into flashcards using AI, then helps you remember them
with short focus sessions and well-timed reviews.

**Main loop:** add a file → AI writes cards → you check them → study in focus sessions → the app
brings each card back when you are about to forget it.

**For:** the user and people they know. Installed directly as an APK. An optional account keeps
devices in sync. No ads, no tracking.

## 2. Decisions

| Topic | Decision | State |
|---|---|---|
| Name | Pomocard | Chosen by user |
| Folder | `My Projects/Pomocard` | Set |
| App ID | `com.pomocard` | Proposed |
| Icon | Lychee timer, `design/icon.svg` | Chosen by user |
| Account | Seamless switching between devices | Chosen by user: Supabase, Google sign-in, GitHub keep-alive |
| Extras | Card review step, exam date, cram mode, backup file | Approved by user |
| Files | PDF, DOCX, TXT, pasted text | Chosen by user (pasted text proposed) |
| AI | Any service: presets plus a Custom option | Chosen by user |
| Key switching | Automatic when a key runs out | Chosen by user |
| Themes | White, Dark, Blue, Pink | Chosen by user |
| Study method | FSRS reviews + Pomodoro + active recall | Proposed |
| Devices | Phones first, must also work on tablets. Android 8.0 and up | Proposed |

## 3. Features in version 1

### 3.1 Add material
- Pick a file with Android's file picker, or paste text. No storage permission needed.
- **PDF:** read the text with PdfBox-Android.
- **DOCX:** it is a zip file, so read `word/document.xml` directly. No extra library.
- **TXT:** read as UTF-8, with a fallback for older encodings.
- Limits: 25 MB per file, and a cap on unzipped size so a broken or hostile file cannot crash the app.
- Scanned PDFs (pictures of pages) contain no text. Detect this and say so plainly.

### 3.2 Make cards
- Options before generating: number of cards (10, 25, 50, AI decides, or any number from 1 to 500), difficulty, card types.
- Card types: **question and answer**, **fill in the blank**, **multiple choice**.
- **Multiple choice:** one right answer and three wrong ones, written by the AI from the same topic
  so they are believable. Choices are shuffled every time.
  - Wrong pick: show the right answer and count it as **Again**.
  - Right pick: counts as known. A lucky guess corrects itself, because the card comes back and gets missed.
  - Right and wrong are shown with a symbol and words, not only colour.
  - Handwritten cards can be multiple choice too: the user types the wrong choices.
  - A card needs exactly one right answer and no repeated choices, or it is dropped.
- Show how many AI requests the file will need before starting.
- Long files are split at paragraph breaks into parts of about 8,000 characters. Progress shows
  per part. If it stops halfway, finished parts are kept and it can resume.
- The AI must return cards in a fixed JSON format. Every card is checked before it is accepted;
  bad cards are dropped, and the user is told how many.
- Each card stores the sentence it came from. If that sentence is not in the file, the card is
  flagged "check this one", because AI can make things up.
- **Review screen:** edit, delete or accept cards before they are saved to a deck.
- Cards can also be written by hand, so the app is useful without any AI key.

### 3.3 AI keys
- Settings → AI keys: add, name, test, reorder, switch off, delete.
- Add as many keys as you like, including several for the same service.
- Each key shows a status: **Ready**, **Resting until 3:40 PM**, **Out of credit**, **Not valid**.
- After a key is added, the app fetches that service's model list so the user picks from real
  models. Model names are not hard-coded because they change often.
- The newest light model on that list is shown first as **Recommended**, so the user doesn't have to
  know the models. The app looks for each service's light kind (such as Flash-Lite, Luna or Haiku).
- Models that can't write cards (image, voice, search, batch and so on) are hidden. If the key may not
  use the picked model, the test says so and the list comes back without it.

| Service | How the app talks to it | Address |
|---|---|---|
| Gemini | OpenAI-style | `https://generativelanguage.googleapis.com/v1beta/openai/` |
| OpenRouter | OpenAI-style | `https://openrouter.ai/api/v1/` |
| NVIDIA NIM | OpenAI-style | `https://integrate.api.nvidia.com/v1/` |
| OpenAI | OpenAI-style | `https://api.openai.com/v1/` |
| Claude | Claude's own API | `https://api.anthropic.com/v1/messages` |
| **Custom** | OpenAI-style | User types the address |

**This is how "include everything" works:** many AI services copy OpenAI's format, so Custom
covers them without new code. Claude gets its own connector because Anthropic says its
OpenAI-style version is mainly for testing.

### 3.4 Key switching rules
Use the first ready key in the user's order. On failure:

| What happened | Code | What the app does |
|---|---|---|
| Too many requests or daily limit | 429 | Rest the key until the time the service gives (`Retry-After` or reset time). If none is given: 1 minute, doubling up to 1 hour. Use next key |
| Out of credit | 402 | Mark "Out of credit". Use next key. User taps Test to bring it back |
| Wrong or disabled key | 401 | Mark "Not valid". Use next key |
| Access or budget refused | 403 | Show the reason, skip this key for this job. Use next key |
| Model no longer exists | 404 | Ask user to pick another model. Use next key |
| Service down or no reply | 5xx, timeout | Retry once, then use next key |
| Request itself is wrong | 400 | Skip this key for this job and record the reason. If a second service also refuses, stop and show the error |
| Error inside a "success" reply | 200 | Treat it as the matching error above |
| No keys left | | Pause the job, keep finished cards, show when the next key is ready |

**Good to know:** Gemini counts its limits per *project*, not per key. Two keys from the same
Google project share one limit, so switching between them does not help. The Add key screen will
say this. Keys from different services are the most reliable backup. Each service's own terms
still apply to using several accounts.

**Speed:** up to 4 requests run at once, each for about 15 cards from its own section of the text.
Parts about the same text take turns, so cards don't repeat. After a limit (429) the job goes on one
request at a time. Gemini and OpenAI are asked for low thinking and OpenRouter for none; a model that
refuses the setting is asked again without it.

### 3.5 Study
Techniques, in order of how much they matter:

1. **Spaced repetition (FSRS-6):** predicts when you will forget each card and shows it just
   before. The app marks multiple choice and typed
   fill in the blank answers itself; on other cards you say whether you knew it. The app works out how hard a card is
   from how often you miss it (changed 2026-12-22 at the user's request). Target: remember 90%.
2. **Active recall:** always try to answer before the card flips.
3. **Mixed practice:** a session can mix several decks.
4. **Pomodoro:** 25 minutes focus, 5 minutes break, a 15-minute break after 4 rounds. All
   adjustable. It helps you start and keep going; the first two are what build memory.

- **Focus session** joins them: start the timer, study due cards, take a break, see a summary.
- The timer keeps correct time with the screen off and notifies you when a round ends.
- A card is never cut off: when time is up, you finish the current card first.
- **Exam date (optional, per deck):** no review is scheduled after the exam.
- **Cram mode:** go through a whole deck without changing its review schedule.

### 3.6 Progress
- Home: cards due today, Start button, day streak.
- Stats: reviews per day, percent remembered, focus minutes.
- One optional daily reminder, off until the user turns it on.

### 3.7 Backup
- Export and import everything as one file. API keys are **never** included.

### 3.8 Account and sync
- **Sign in with Google**, one tap, no password to make or forget. Runs on Supabase's free plan.
- **Optional:** the app works fully without an account. Signing in later uploads what is already
  on the phone and merges it with the account; nothing is overwritten without asking.
- **Synced:** decks, cards, review schedule and history, focus sessions, exam dates, theme and
  timer settings.
- **AI keys sync too** (changed 2026-12-23 at the user's request). They travel over HTTPS and are locked again on each
  device, but are readable in the database by whoever owns the Supabase project or gets into the account.
  Resting and error states stay on each device.
- **Not synced:**
  the original PDF/DOCX files (only the cards made from them).
- **Works offline:** everything saves on the phone first, then syncs when there is internet.
- **Same thing changed on two devices:** the newest edit wins. Reviews are only ever added, never
  overwritten, and a card's schedule follows its latest review.
- Settings shows the account, "Last synced", **Sync now**, **Sign out** and **Delete account and
  cloud data**.
- Sign out asks whether to keep or remove the decks on that device, and warns first if anything
  has not synced yet.
- Needs Google Play services. Phones without them can still use the app and backup files.

**Supabase, with no other server.** The app talks straight to Supabase, so Render is not needed.
AI calls go from the phone straight to the AI service.

**Keep-alive:** Supabase pauses free projects after 1 week without activity. A GitHub Actions file
(`.github/workflows/keep-alive.yml`) makes a small real database request every 2 to 3 days.
- The repo is **private**: GitHub switches off scheduled jobs in public repos after 60 days
  without repo activity.
- This is a workaround, not something Supabase guarantees. If the project is paused, the app keeps
  working on each phone and only syncing waits until it is unpaused.
- The free plan has no automatic backups and allows 2 active projects.
- Ask the user before creating the Supabase project or GitHub repo, or before anything costs money.

### 3.9 App updates
- The app looks for a new version when it opens and about every 12 hours in the background.
- A new version shows a notification once, and a window with what changed: **Update now** or **Later**.
  Never while studying. Settings → App updates checks by hand.
- The file is downloaded, checked against its fingerprint, and installed by Android, which only accepts
  the same app signed with the same key. Newer Android versions may skip the confirmation.
- Versions come from the releases of the public repo `4cesu/PomoCard` (public since 2026-12-23).
  **A release only reaches users when it is not marked as a pre-release.** It needs a higher
  `versionCode`, a tag like `v0.1.5`, the APK, and plain notes, because users read them inside the app.

## 4. Screens

0. **Welcome** (first launch): Continue with Google, or Use without an account
1. **Home:** due today, start focus session, recent decks
2. **Decks** → **Deck details** → **Edit card**
3. **Create:** choose file or paste → options → progress → review cards
4. **Study:** card, timer, rating buttons → summary
5. **Stats**
6. **Settings:** account and sync, themes, AI keys, timer, reminder, backup

Bottom bar: Home, Decks, Create, Stats. Settings is a gear icon at the top.

## 5. Look

**Signature:** the timer is a lychee. Its bumpy shell peels away as focus time passes, and it is
fully peeled at the break. Fonts: Gabarito for headings and the timer, Atkinson Hyperlegible Next
for everything else because it is made for easy reading.

Approved colours. The lychee takes the theme's main colour:

| Theme | Background | Cards | Text | Main colour |
|---|---|---|---|---|
| White | `#FFFFFF` | `#F5F5F7` | `#1D1B20` | `#C22A45` |
| Dark | `#121316` | `#1D1F24` | `#ECEDEF` | `#FF8A9B` |
| Blue | `#EAF2FF` | `#FFFFFF` | `#0F2344` | `#1F57C8` |
| Pink | `#FFEFF3` | `#FFFFFF` | `#3D1422` | `#B8275A` |

- First launch follows the phone: White or Dark. After that, the user's choice.
- Question and answer text is always the most readable thing on screen.
- Text contrast at least 4.5:1 in every theme. Tap targets at least 48 dp.
- Works with large system text and TalkBack. Never use colour alone to show meaning.
- Respect the phone's "remove animations" setting.
- **Every screen size:** the layout follows the window size, not the device, so split screen works too.
  - Phones: bar at the bottom, one column.
  - 600 dp and wider (foldables, tablets, phones on their side): menu on the left side.
  - 840 dp and wider, or a phone on its side: two panes, such as deck list and open deck.
  - Studying in landscape: card on the left, buttons on the right. Bigger card text on tablets.
  - Every new screen is checked at 5 sizes: small phone, phone on its side, foldable, tablet both ways.
  - Test at large system text too.

## 6. Privacy and safety

- API keys are encrypted with Android Keystore, hidden on screen, never logged, and left out of
  Android's automatic backup and our export.
- Keys are sent only to the service they belong to and, when signed in, to the user's own account. Always over HTTPS.
- Before the first generation, say clearly: *the text of your file is sent to the AI service you
  chose*.
- Without an account, everything else stays on the phone. With one, the items listed as synced in
  3.8 are also stored in Supabase. The Welcome screen says so.
- Row Level Security is on for every table, so each person can read and write only their own data.
  The app contains only Supabase's publishable key, never the secret one. Automated tests
  prove that one account cannot open another's.
- Deleting the account removes its cloud data too.
- File text is treated as study material, never as instructions to the AI.
- No API key is ever written in the code or this folder.

## 7. How it is built

- **Kotlin + Jetpack Compose**, a normal native Android app. Start from QuizRun's build
  configuration, which is already on this PC.
- **Room** for decks, cards and reviews. **DataStore** for settings.
- **OkHttp 5.4.0** for AI calls. 5.5 needs a newer Android build version than this project uses.
- **PdfBox-Android 2.0.27.0** (Apache 2.0). Last release was January 2023, so it sits behind a
  small `TextExtractor` interface and can be swapped.
- **FSRS-6 scheduler:** our own small version in `study/Fsrs.kt`. FSRS-Kotlin was dropped because its
  code has calculation bugs. Ours follows the official Python version (py-fsrs, MIT) and is tested
  against 720 reviews produced by it.
- **Supabase Auth + Postgres** for the account and sync. Room stays the main copy, so
  studying never waits for the internet.
- **WorkManager** so syncing and card generation survive leaving the app.

```
Pomocard/
  plan.md
  design/              icons and approved mock-ups
  app/src/main/java/com/pomocard/
    data/              Room database, settings, encrypted keys, backup
    extract/           PDF, DOCX, TXT to plain text
    ai/                connectors, key switching, prompt, card checking
    sync/              Google sign-in, upload, download, merge
    study/             FSRS, session, Pomodoro timer
    ui/                screens, shared components, theme
```

**Saved data** (synced items use globally unique IDs, a last-changed time and a deleted mark from
Phase 2 on, so sync does not need a rebuild later)
- `Deck`: name, exam date, created
- `Card`: deck, type, question, answer, choices, source sentence, flagged
- `CardSchedule`: card, due, stability, difficulty, state, last review
- `ReviewLog`: card, rating, time, time taken
- `FocusSession`: start, focus minutes, cards reviewed
- `GenerationJob` and its parts: progress, so work can resume
- `ApiKey`: service, label, address, model, encrypted key, order, status, resting until

## 8. Build order

One phase at a time. A phase is done only when its check passes on the emulator, with a screenshot
(Phase 1 is checked in the browser).

- [x] **Phase 0: Setup.** (Done 2026-12-22, opened on the Pixel 8 Pro emulator.) Empty app with the lychee icon.
  *Check:* installs and opens. Build with the Java in `Android Studio1/jbr`; the one in
  `Android Studio/jbr` is broken.
- [x] **Phase 1: Mock-ups.** (Approved 2026-12-22, `design/mockups.html`.) Phone-sized HTML of Welcome, Home, Create, Review cards, Study, AI keys and
  Account, in all 4 themes. *Check:* **user approves the look** before any real screen is built.
- [x] **Phase 2: Decks and studying.** (Done 2026-12-22. 14 tests pass; checked on the emulator.) Themes, manual cards, FSRS reviews.
  *Check:* make a deck, study it, restart the app, and due dates are still right.
- [ ] **Phase 3: AI keys.** (Built 2026-12-22 and tested with a pretend AI service. **Still open: one real key.**) Add, test, encrypt, switch.
  *Check:* automated tests with a fake server cover every row in 3.4, plus one real key.
- [ ] **Phase 4: Files to cards.** (Built 2026-12-22. PDF, DOCX, TXT and scanned PDF checked with made-up files and the pretend AI. **Still open: real study files with a real AI.**) Extract, generate, check, review, resume.
  *Check:* one real PDF, DOCX and TXT each become a saved deck. A scanned PDF gives a clear message.
- [x] **Phase 5: Focus sessions.** (Done 2026-12-22. The notice came on time with the screen off, and the round survives a phone restart.) Timer, breaks, notifications, exam date, cram mode.
  *Check:* a round ends on time with the screen off.
- [x] **Phase 6: Stats, reminder, backup.** (Done 2026-12-22. Export, reinstall and import checked.)
  *Check:* export, reinstall, import, and everything except API keys returns.
- [ ] **Phase 7: Account and sync.** (2026-12-22: free Supabase project PomoCard made in Singapore, in the user's Pomocard organization. Table, privacy rules and keep-alive job written; `supabase/tests/privacy.sql` passes. Google sign-in set up in Google Cloud project `pomocard`, in Testing mode. Nobody has to be added by hand: Google exempts apps that only ask for name, email and profile ([rules](https://support.google.com/cloud/answer/15549945)). Asking for anything more ends that exemption. App side built, security review done and all findings fixed, two-phone tests pass. **Still open:** a real sign-in and sync on two devices.) Google sign-in, sync, merge, sign out, delete account.
  *Check:* make a deck on device A and it appears on device B. Study offline on both, reconnect, and
  no review is lost. One account cannot read another's data.
- [ ] **Phase 8: Finish.** (Code and security reviews of Phases 2 to 6 done 2026-12-22 and all findings fixed. **Still open:** a TalkBack check, reviews of Phase 7, signed APK, real phone.) Accessibility, tablet layout, code and security review, signed APK.
  *Check:* full loop works on a real phone.

Tests: at least 80% coverage on `extract`, `ai`, `study` and `data`. Main screens are checked on
the emulator.

**Signing key:** made 2026-12-22 for the first release and kept outside this project. The user must back it up. Without it, updates cannot be installed
over the old app. It never goes in git. Its fingerprint must
also be added to the Google sign-in setup, or Google sign-in fails in the final APK.

## 9. Not in version 1

Suggestions for later, not promises:
- Photos and scanned PDFs (text recognition)
- PowerPoint files
- Anki import and export
- Home screen widget
- AI explains a card you keep getting wrong
- Email and password sign-in
- Google Play release

## 10. Needed from the user

1. Done: plan and account details approved.
2. Approve the mock-ups in Phase 1.
3. By Phase 3: at least one API key, typed into the app itself. **Never paste a key in chat.**
4. By Phase 4: a real study file or two to test with.

5. By Phase 7: a free Supabase project slot, a private GitHub repo and a Google sign-in setup (guided),
   and two devices or emulators to test with.

## Sources checked 2026-12-22

- Gemini: [OpenAI-style access](https://aistudio.google.com/docs/openai), [limits](https://aistudio.google.com/docs/rate-limits)
- Claude: [OpenAI compatibility](https://platform.claude.com/docs/en/api/openai-sdk)
- OpenRouter: [errors](https://openrouter.ai/docs/api/reference/errors-and-debugging)
- NVIDIA NIM: address comes from [third-party pages](https://freellm.net/providers/nvidia-nim); confirm in Phase 3
- OpenAI, Claude, Gemini, OpenRouter and NVIDIA addresses all answered on 2026-12-22
- [FSRS-Kotlin](https://github.com/open-spaced-repetition/FSRS-Kotlin), [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android)
- Supabase: [free plan limits and pausing](https://supabase.com/pricing)
