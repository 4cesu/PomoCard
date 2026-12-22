# PomoCard

An Android flashcard app. Give it a PDF, Word file or text and an AI writes the cards. You study them in
Pomodoro rounds, and each card comes back just before you would forget it.

- Works with Gemini, OpenRouter, NVIDIA NIM, OpenAI, Claude and services that copy OpenAI's format
- Uses your own API keys, kept encrypted on the phone, and switches to the next one when a key runs out
- Optional Google sign-in that syncs decks, progress and AI keys between devices. Synced keys are private from other
  users, but whoever runs the app's database can read them
- Tells you about new versions and installs them when you agree
- Question and answer, fill in the blank, and multiple choice cards
- Exam dates, cram mode, stats, a daily reminder and a backup file
- White, Dark, Blue and Pink themes, on phones and tablets

## Install

Needs Android 8 or newer. Download the APK from [Releases](../../releases), open it on the phone and allow the install.

## Build

Open the folder in Android Studio, or run `./gradlew assembleDebug`. Tests: `./gradlew testDebugUnitTest`.

The full plan, and what is still missing, is in [plan.md](plan.md).
