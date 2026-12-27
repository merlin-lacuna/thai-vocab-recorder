# Thai Vocab Recorder

An Android app to capture Thai words and phrases that you hear or see in daily life.

**How to use it:** open the app, hold the red button, say the word, release.
The app saves the audio clip, converts it to Thai text with Google speech recognition,
and uploads both to a shared database. The other app (a drill app) can read the same
database later.

```
 ┌──────────────────────────────┐
 │ ☁ All saved to database      │  ← tap here once to connect the database
 │ [Field work] Lingping 🎓Boom 🎓Ae │  ← where you are (lesson = teacher)
 ├──────────────────────────────┤
 │ ตลาดน้ำ                    ▶ │  ← tap a row to correct the text or add a note
 │ ตลาดนํ้า · ตลาด น้ำ          │     (other recognition candidates)
 │ 1 Nov, 14:02                 │
 │ ขอบคุณครับ                 ▶ │
 ├──────────────────────────────┤
 │            ( 🎤 )        ⌨   │  ← hold to record   /  type a word you read
 │             Hold             │
 └──────────────────────────────┘
```

## Parts of the project

| Part | Location | Purpose |
|---|---|---|
| Phone app | `app/` | The recorder. Kotlin + Jetpack Compose. Works offline; uploads when the phone has a network connection. |
| Tablet app | `boox/` | Handwriting capture for the Boox Note Air2 Plus (see "Tablet app (Boox)" below). |
| Practice app | `practice/` | Pronunciation practice on the phone (see "Practice app" below). |
| Shared code | `core/` | Local store, Supabase client, sync job, updater and the windows that both apps use. A change here affects both apps. |
| Server function | `supabase/functions/practice/` | Edge Function for the practice app: prepares an item and processes an attempt. |
| Server function | `supabase/functions/process/` | Edge Function with the steps `transcribe` (speech), `read` (handwriting) and `enrich` (meaning). |
| Server function | `supabase/functions/read-sign/` | Edge Function for Photo mode: reads the Thai phrases on a photo of a sign. |
| Database schema | `supabase/migrations/` | Tables, security rules and audio storage for Supabase (hosted PostgreSQL). One SQL file per change, applied in name order. |
| Build | `.github/workflows/build.yml` | GitHub Actions builds the app that a push changed (both apps for a change in `core/`). |

## Set-up (one time, about 10 minutes)

### 1. Create the database

1. Create a free account and a new project at <https://supabase.com>.
   Choose a region near you (for example Singapore).
2. Create the tables. Use **one** of these two ways:
   * **Automatic (GitHub integration):** in Supabase, open
     **Project Settings → Integrations → GitHub**, connect this repository, set the
     Supabase directory to `supabase`, and switch on **Deploy to production** for the
     branch `main`. When this code is merged into `main`, Supabase runs the files in
     `supabase/migrations/`. Later database changes arrive the same way.
   * **Manual:** open **SQL Editor → New query**, paste the content of each file in
     `supabase/migrations/` (oldest first), and click **Run**.
3. Open **Authentication → Users → Add user → Create new user**.
   Enter your email and a password, and select **Auto Confirm User**.
   The app (and later the drill app) signs in with this account.
4. Open **Project Settings → API Keys** (or **Settings → API** in older projects) and note:
   * the **Project URL**, for example `https://abcdefgh.supabase.co`
   * the **publishable key** (`sb_publishable_…`) or, in older projects, the **anon public** key.

   Do **not** use the secret / service_role key in the app.

### 2. Install the app on the Pixel

1. On the phone, open the GitHub page of this repository →
   **Releases → Latest build** and download `thai-vocab-recorder.apk`.
   (Builds of other branches are available under **Actions → Build APK → Artifacts**
   as a zip file that contains the APK.)
2. Open the downloaded file. Android asks you to allow installation from this source
   (browser or Files app) one time. Allow it, then install.
3. New versions install over the old version. Your local entries are kept.
   **Do not uninstall first**: that deletes words that are not uploaded yet.
4. Later updates: when a newer build exists, the app shows a banner
   **"New version (build N) – tap to install"**. One tap downloads it and opens
   Android's installer. The first time, Android asks you to allow installs from this app.

### 3. Connect the app

Open the app and tap the line at the top (**Not connected to database**). Enter the
Project URL, the publishable key, and the email and password from step 1.3.
The app stores only a login token; the password is not saved.

## How the app works

* **Capture:** the microphone records 16 kHz mono WAV while you hold the button
  (maximum 60 seconds). Clips shorter than 0.4 seconds are ignored.
* **Context:** the labels above the record button select where the word comes from.
  Built-in: *Field work* (default), *Just wondering* (looked up out of curiosity),
  *Lingping* (club), and lessons with *Kru Boom* or *Kru Ae*. **✎ Labels** opens a window to
  add your own labels (table `capture_contexts`, synced between phones). **Tap a selected
  label of your own again**, or tap it in the Labels window, to rename or delete it. Delete
  removes the label completely when no word uses it; otherwise it is only hidden, and those
  words keep it. The choice is saved with each entry and
  can be changed later in the edit window. It returns to *Field work* after 4 hours
  without a recording.
* **Thai text and meaning (two steps):** after upload, the app calls the Supabase Edge
  Function `process` (`supabase/functions/process/`) twice:
  1. `step: "transcribe"` sends the clip to ElevenLabs speech-to-text (Thai). The list shows
     the Thai text as soon as this step returns (a few seconds).
  2. `step: "enrich"` sends the Thai text to Claude (Anthropic API), which returns the
     standard spelling, strict Paiboon+ romanization, English meaning, word/phrase and part
     of speech. Meanwhile the list shows "Getting meaning…".

  The function saves the results in the database and returns the row to the phone. A
  corrected spelling replaces `thai`; the original transcript stays in `thai_alternatives`.
  Rows with `enrichment_status = 'reviewed'` are never changed by the AI.
  Keys are stored only in Supabase (**Edge Functions → Secrets**): `ELEVENLABS_API_KEY`
  and `ANTHROPIC_API_KEY`. Optional: `CLAUDE_MODEL` (default `claude-sonnet-5-5`) and
  `CLAUDE_EFFORT` (default `low`). Errors are saved in `transcription_error` /
  `enrichment_error`.
* **Native speaker switch** (left of the record button): when it is ON, the button turns
  blue, a new recording is saved as the native pronunciation (`native_audio_path`, with
  `native_audio_source` = `human:Kru Boom`, `human:Kru Ae` or `human:native speaker`), and
  the play buttons play native clips where they exist. A blue speaker icon marks words
  that have a native clip. The switch turns off after 4 hours without a recording.
* **Photo mode:** the **Voice / Photo** switch above the context labels changes the
  record button into a camera button, with a gallery button next to it. The app sends the
  photo of a sign (at most 1600 pixels on the long side) to the Edge Function `read-sign`
  (`supabase/functions/read-sign/`). Claude (`READ_MODEL`, default `claude-opus-5-5`)
  returns the Thai phrases on the sign with a box for each phrase. The Sign screen shows
  the boxes on the photo and a list of the phrases. Tap a box or a list row to select a
  phrase, then tap **Save**. The app saves one word per phrase, with `source = 'phone_sign'`,
  the current context label and a cut-out of the sign. The list shows the cut-out on the
  left of the word; the edit window has **Remove picture**. The `enrich` step then adds
  romanization and meaning, and keeps the printed spelling. The server waits at most 75
  seconds for Claude; the phone waits at most 90 seconds. The switch is disabled while you
  record a clip. The server does not keep the photo.
* **Edit a word** (tap it): Thai text, notes, context, **Remove my recording**,
  **Remove native clip**, **Delete** (the whole word). The audio file stays in storage;
  only the link from the word is removed.
* **Waveform and playback:** bars show the microphone level while you record. During
  playback, a ring around the play button shows the progress; tap again to stop.
* **Offline first:** each entry is first saved in a local SQLite database on the phone.
  A background job (Android WorkManager) uploads the entries when a network is available
  and retries automatically after an error.
* **Download:** at each sync (and each time you open the app), the app downloads the
  newest 500 words and their audio from the database. So the list also shows changes
  made in the Supabase dashboard (for example a corrected spelling, an English meaning),
  and your history comes back after a reinstall. Local changes that are not uploaded
  yet always win. A word deleted in the dashboard also disappears from the phone.
* **Edits and deletes** on the phone are also uploaded. A delete sets `deleted_at` in the
  database (soft delete), so other apps can ignore the item.

## Tablet app (Boox)

The app in `boox/` ("Thai Writing") captures words that you write with the pen on a Boox
Note Air2 Plus (Android 11). It writes to the same table `vocab_items` as the phone app,
with `source = 'boox_handwriting'`, and it shows the words from the phone in its list.

```
 ┌────────────────────────────────────────────┐
 │ ☁ All saved to database                    │  ← tap to connect the database
 │ [🔍 Search: Thai, sound or English       ] │  ← filters the list while you type
 │ [All] Lingping 🎓Boom 🎓Ae Field work …     │  ← one tap: only the words of that label
 ├────────────────────────────────────────────┤
 │ [handwriting]  มด                           │  ← tap a row to correct or delete it
 │                mót · ant                   │
 ├────────────────────────────────────────────┤
 │ [Field work] Lingping 🎓Boom 🎓Ae ✎ Labels  │  ← the same labels as on the phone
 │ ┌────────────────────────────────────────┐ │
 │ │ THAI OR PHONETIC                       │ │  ← write the word here
 │ ├────────────────────────────────────────┤ │
 │ │ ENGLISH, OPTIONAL                      │ │  ← your own translation, if you want
 │ └────────────────────────────────────────┘ │
 │ [Clear] [Eraser] [⌨] [Next: Phonetic] [Next: ไทย] │
 └────────────────────────────────────────────┘
```

* **Install:** download `thai-vocab-boox.apk` from **Releases → Latest build** on the
  tablet, or install it over USB (`adb install`). For USB, switch on **USB Debug Mode** on
  the Boox: **Apps** tab → menu at the top right → **Manage apps**.
* **Write and save:** write a word or a short phrase in the upper zone. Press
  **Next: ไทย** when you wrote Thai script, or **Next: Phonetic** when you wrote the sound
  in Latin letters. The app saves the handwriting as PNG images, clears the box at once,
  and shows the new row at the top of the list. The app does not ask any question.
* **Search and filter:** the search box looks at the Thai text, the romanization (accents
  are optional: `mai` finds `mâi`), the English meaning, the notes and the text that you
  wrote. The row under it has one chip for each label that a word in the list has. A tap
  on a chip shows the words of that label only; a tap on **All** shows every word. The
  list is always sorted by time, newest first. After **Next**, the app removes a search
  text or filter that would hide the new word.
* **Erase:** turn the stylus around and move its eraser end over the ink. For a stylus
  without an eraser end, press **Eraser** (the button turns black), move the pen over the
  ink, and press **Eraser** again to write. A grey trail shows where the eraser was. When
  the pen is lifted, the app removes the ink under the trail; the rest of a stroke stays.
* **Two zones:** a stroke belongs to the zone where it starts, so a long tail of a Thai
  letter may cross the line. The lower zone can stay empty.
* **Reading:** the sync job uploads the images to the Storage bucket `vocab-handwriting`
  and calls the Edge Function `process` with `step: "read"`. Claude reads the images. The
  button that you pressed is stored in `written_script`, so Claude does not have to decide
  which script the image contains. Your English translation is given to Claude as a hint.
  * Thai script: the text goes into `thai`, with up to four other readings in
    `thai_alternatives`. The status becomes `done`.
  * Phonetic: the Latin letters go into `written_text`, and the most likely Thai word goes
    into `thai`. The status becomes `guessed`, and the row shows the mark **GUESSED**.
  * The app then calls `step: "enrich"`, as the phone does. `enrich` writes its own meaning
    into `english`; your translation stays in `written_english`. The row shows both.
* **Edit a word** (tap it): Thai text, notes, context, **Read again as the other type**
  (when you pressed the wrong Next button), **Remove handwriting image**, **Delete**.
* **Pen input:** the Onyx pen library (`onyxsdk-pen`) draws the ink without delay. On a
  device without that library, the app draws from normal touch events.
* **Offline:** entries wait on the tablet and are uploaded and read when Wi-Fi returns.

## Practice app

The app in `practice/` (`app.thaivocab.practice`) is for pronunciation practice on the
phone. It has its own list of words and phrases, and the same login as the other apps.

**One round:**

1. The app shows one item: Thai text, romanization and English. Items with a low score in the last attempts come up more often.
2. Tap **Thai** to hear the model recording. **Thai speed** changes its speed (100%, 75%,
   50%); the pitch stays the same. An item without a native recording gets a
   recording from Paxa text-to-speech on its first use.
3. Hold the red button, say the word or phrase, release the button.
4. Compare the two recordings with the buttons **Thai**, **Me**, **Thai, then me**,
   **Word by word** (phrases only) and **Overlay**. You can record again; only the last
   recording counts.
5. Tap a score from 1 (far from the model) to 5 (same as the model).
6. After the score, the app shows the text that ElevenLabs heard and the text that Paxa
   heard, each with the mark "match" or "different". For a difference, a short
   explanation of the likely error is below the texts. The app does not show these texts
   before the score, so the score does not depend on the two services.
7. Tap **Again** for the same item or **Next** for another item.

**The pronunciation list:** "I remember this word" and "I can pronounce this word" are two
different things, so the app has its own list in the table `pronunciation_items`, with its own
copy of each text and model recording. The rounds use this list only. Quiz answers and changes
in the vocabulary do not change the list, and the list does not change the vocabulary.

* **My list** opens the list. Type a word or phrase in Thai or English and tap **Add**: the
  server fills in the Thai text, the romanization and the meaning. You can also add words from
  your vocabulary there. The same Thai text is in the list at most once.
* Tap an entry to practise it, to change its texts, to write a note (for example the similar
  words that a phrase trains), or to remove it. The scores stay after a removal.

The statistics screen (bar-chart button) shows how often each service agrees with your
scores, the items with the weakest first, and the attempts of each item. Tap an attempt
to play its recording; the button on its right deletes the attempt. The server deletes
recordings of attempts after 30 days; the scores and the texts stay.

**Server:** the Edge Function `practice` (`supabase/functions/practice/`) prepares an item
(model recording, word split, word times) and processes an attempt (two transcriptions,
comparison, explanation, word times). It needs the secrets `ELEVENLABS_API_KEY` and
`ANTHROPIC_API_KEY`, and the new secret `PAXA_API_KEY` (**Edge Functions → Secrets**).

**Tests for the server code:**

```bash
node --test supabase/functions/_shared/compare_test.ts supabase/functions/_shared/wordtimes_test.ts
```

**Build:** `./gradlew :practice:assembleRelease`. GitHub publishes the file
`thai-vocab-practice.apk` in the "latest" release; the app offers a new version in a banner.

## Chat apps (MCP server)

The Edge Function `vocab-mcp` (`supabase/functions/vocab-mcp/`) is an MCP server. AI chat
apps (Claude, ChatGPT, Gemini) use it to save Thai words from a conversation into
`vocab_items`, on any device, including their Android apps.

* **Address, one per chat app:**
  `https://vazojhdllcilzbdtavww.supabase.co/functions/v1/vocab-mcp/<MCP_TOKEN>/<app>`,
  where `<app>` is `claude`, `chatgpt` or `gemini`. The part `<app>` selects the context
  label of new words (*Claude*, *ChatGPT*, *Gemini*). The server creates the label the first
  time; you can rename or delete it in the phone or tablet app like any other label.
* **Access:** the secret code `MCP_TOKEN` in the address (Supabase → Edge Functions →
  Secrets). Anyone with the address can write words, so keep it private. To block an old
  address, set a new value for `MCP_TOKEN` and update the connectors. `VOCAB_USER_ID` is the
  user whose words the server writes. The function is deployed with `--no-verify-jwt`.
* **Tools:**
  * `add_vocab`: saves words (Thai script). The chat model must also send the romanization
    (the full Paiboon+ rules are in the tool description), the English meaning, `word` or
    `phrase`, and the part of speech. Such words are saved as they are, with
    `enrichment_status = 'enriched'`. A word without romanization or English goes to the
    `enrich` step of `process` instead; the chat's English is then kept in
    `written_english`. Words with the same Thai text are skipped.
  * `find_vocab`: searches all saved words (phone, tablet and chats).
  * `update_vocab`, `delete_vocab`: correct or delete words saved from a chat
    (`source = 'chat_mcp'`). Words from the phone or the tablet stay protected.
* **Connect a chat app** (menu names can differ between app versions):
  * **Claude:** claude.ai → **Settings → Connectors → Add custom connector**. Name:
    `Thai vocab`, URL: the `claude` address. The connector is then also available in the
    Android app. Switch it on in a chat with the tools button.
  * **ChatGPT:** chatgpt.com → **Settings → Apps & Connectors** → **Advanced settings** →
    switch on **Developer mode** → **Create**. URL: the `chatgpt` address, authentication:
    **No authentication**. Custom connectors depend on the ChatGPT plan.
  * **Gemini:** the Gemini CLI reads MCP servers from `~/.gemini/settings.json`:
    `{"mcpServers": {"thai-vocab": {"httpUrl": "<the gemini address>"}}}`.
* **In a chat:** for example, "Save the words from this conversation to my Thai vocab."

The romanization rules and the word classes are in `supabase/functions/_shared/romanization.ts`,
shared by `process` (enrich step) and `vocab-mcp` (tool description).

## The database, for other apps

Table `vocab_items` (see `supabase/migrations/` for all columns). The numbers refer
to the hand-written specification (171.0 – 171.11).

| Column | Spec | Filled by | Content |
|---|---|---|---|
| `id` | 11 | input app | UUID, created on the phone |
| `captured_at` | 1 | input app | date and time (UTC) |
| `context`, `teacher` | 0 | recorder | `field` (default), `wondering`, `lingping_club`, or `lesson` with teacher `Boom` / `Ae` |
| `source` | 140 | each input app | `field_recorder` (phone), `phone_sign` (phone, Photo mode), `boox_handwriting` (tablet), `chat_mcp` (chat apps), later `lesson_recorder`, `pickup_thai`, … |
| `thai`, `thai_alternatives` | 2 | recorder | Thai script from speech recognition, or typed |
| `audio_path` | 7 | recorder | original recording in the Storage bucket `vocab-audio` (always kept) |
| `image_path`, `english_image_path` | – | tablet | handwriting images of the upper and the lower zone, in the Storage bucket `vocab-handwriting` |
| `written_script` | – | tablet | `thai` or `phonetic`: the Next button that the user pressed |
| `written_text`, `written_english` | – | `read` step | the two zones as Claude read them |
| `notes` | – | recorder | free text |
| `romanization` | 3 | later | |
| `english` | 4 | later | |
| `entry_type` | 5 | later | `word` or `phrase` |
| `part_of_speech` | 6 | later | `noun`, `verb`, `adjective`, `preposition`, `article`, `classifier`, `particle`, … |
| `native_audio_path`, `native_audio_source` | 8 | batch job | native Thai pronunciation (text-to-speech API or a native speaker) to compare with your own recording; `native_audio_source` names the API and voice. See `docs/batch-import.md`, section 6. |
| `quality`, `duplicate_of` | 172, 173 | admin | `ok`, `junk`, `mispronounced`, `duplicate` |
| `transcription_status` | – | recorder, tablet | `pending`, `done`, `guessed` (Thai guessed from phonetic handwriting), `failed`, `manual` |
| `enrichment_status` | – | enrichment step | `new` → `enriched` → `reviewed` |
| `updated_at`, `deleted_at` | – | input app | `deleted_at` is set when you delete on the phone |

Table `quiz_events` (spec 9 and 10) is for the drill app: one row each time a
question is asked, with `asked_at`, `answered_at` and `correct`. The recorder never
writes to it. The view `vocab_stats` gives `times_asked` and `times_correct` per item,
and the view `quiz_weekly` gives the results per week.

View `vocab_active` contains only the items that are not deleted and have `quality = 'ok'`.

### Quiz emails (`quiz_schedule`)

The Edge Function `daily-quiz` gives the quiz emails to the mail job on the Hetzner server
(`server/quiz-mailer/`). Table `quiz_schedule` has one row per weekday (1 = Monday), in
the time zone of the function (`QUIZ_TIME_ZONE`, default Asia/Bangkok):

| Column | Meaning |
|---|---|
| `send` | false = no quiz email on this weekday |
| `send_times` | the send times of the day, for example `{07:00,13:00,18:00}`; one email per time, at most 8. The old column `send_time` (one time per day) is removed. |
| `label` | a label key (`vocab_items.context`) or a teacher name (`vocab_items.teacher`); null = any word |
| `period` | `previous_week` = words collected in the calendar week before the current one (Monday to Sunday, `captured_at`, else `created_at`); `any` = any time |

Word choice for each email: the function tries three word lists in this order and uses
the first list that has a word without an email quiz in the last 7 days:
1. label + period, 2. label + any time, 3. any word + any time.
When a list has words, but each of them had an email quiz in the last 7 days, the
function also goes to the next list. Only list 3 uses its words again when all of them
had a quiz in the last 7 days.

An email is due when its send time has passed. `?action=next` gives a quiz only while
fewer emails were sent today than are due, so a second start of the mail job at the same
send time sends no second email. The subject holds the send time of the slot, for example
`Thai Sentence Quiz - 12/12/2026, 13:00`.

After a correct answer, the quiz page shows a **Next quiz** button. The button gets a
practice quiz with any word (`?action=more`, the same word choice and prepared quizzes as
the quiz app) and shows it on the same page. The function accepts the button only from a
quiz created in the last 14 days, and stops it after 60 practice quizzes in 24 hours.
Answers to these quizzes have `quiz_events.quiz_type = 'web_sentence_timed'`.

An answer time over 3 minutes does not count: the function saves the row in `quiz_events`
with `time_valid = false`. For time statistics, use only rows with `time_valid = true`;
the column `correct` counts in all rows.

Each quiz can be finished once. The first correct answer sets `email_quizzes.completed_at`.
When the same email link or notification is opened again, the page and the quiz app show
"You already took this quiz", and the function saves nothing. A quiz with only wrong answers
stays open.

Other apps can use the database with any Supabase client library
(JavaScript, Python, Dart/Flutter, Kotlin, Swift) or with plain HTTP (REST API).
They sign in with the same email and password; Row Level Security makes sure that each
user sees only their own items. To play an audio clip, create a signed URL for
`audio_path` in the bucket `vocab-audio`.

Rule for every new input source: write to `vocab_items`, set `source` to a new name,
and use `enrichment_status = 'new'` so that the enrichment step finds the new items.

## See the screens without a phone

**Android Studio (fastest):**

1. Install Android Studio from <https://developer.android.com/studio> and open this
   folder (**File → Open**). The first Gradle sync downloads the Android SDK and takes
   some minutes.
2. Open `app/src/main/java/app/thaivocab/recorder/ui/Previews.kt` and click **Split**
   (top right of the editor). The screens appear with sample Thai entries: list,
   dark mode, recording, first start, and the edit dialog.
3. Change colours, sizes or text in `MainScreen.kt`, `Dialogs.kt` or `Theme.kt`.
   The previews update automatically.

**Screenshots from GitHub:** every build also saves PNG screenshots of the main
screens under **Actions → Build APK → (run) → Artifacts → screenshots**.

## Build on your own computer

Open the project in Android Studio, or build one app by name. Gradle needs JDK 17 or newer.

```bash
./gradlew :app:assembleRelease
```

```bash
./gradlew :boox:assembleRelease
```

The APK files are in `app/build/outputs/apk/release/` and `boox/build/outputs/apk/release/`.

The signing key `app/personal.keystore` is in the repository on purpose: all builds then
have the same signature, so a new APK installs over the old one. This is acceptable for
a personal app that is not published in the Play Store.
