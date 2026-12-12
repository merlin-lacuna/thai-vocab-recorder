# Pronunciation practice app – design

Date: 2026-12-12. Status: approved in discussion, not built yet.

## Purpose

A fourth Android app for pronunciation practice. The app shows a word or a phrase from
`vocab_items`, plays a model recording, records the user's attempt, and lets the user
compare both recordings by ear. The user then scores the attempt from 1 to 5. Two
speech-to-text services transcribe the attempt, and a difference between a transcription
and the target text is used as evidence of a pronunciation error.

The app replaces the "Thai Tone Coach" web app from July 2026 (repository
`thai-tone-coach`, kept as an archive). The new app drops the pitch contour analysis, the
submetric scores, the spectrograms and the mouth diagrams of that web app. The
comparison playback modes of the web app are kept.

## One practice round

1. The app shows one item: Thai script, romanization and English meaning. A label filter
   (for example Boom, Ae, Lingping) narrows the choice, as in the quiz app.
2. The user taps **Thai** to hear the model recording.
3. The user holds the record button, says the word or phrase, and releases the button.
4. Before the score, the user compares the recordings as often as needed:

   | Button | Playback |
   |---|---|
   | **Thai** | The model recording. |
   | **Me** | The user's attempt. |
   | **Thai, then me** | The whole model recording, then the whole attempt. |
   | **Word by word** | For each word of a phrase: the model's word, then the user's word. Both clips of one word play at the same length. |
   | **Overlay** | The model recording and the attempt at the same moment. Leading silence is cut from both clips, so both voices start together. |

   The user can record again before the score. Only the last recording counts as the
   attempt.
5. The user taps one of five large buttons, 1 to 5.
6. The app then shows the ElevenLabs text and the Paxa text, each with a match or
   mismatch mark. For a mismatch, a short explanation of the likely pronunciation error
   appears below the texts.
7. The user taps **Again** for the same item or **Next** for a new item.

The score comes before the transcriptions on purpose: the user's score stays independent
of the two services, so the statistics can compare the user's judgement with each service.

## Model recording

- An item with `native_audio_path` uses that clip.
- For an item without a native clip, the server asks Paxa text-to-speech to speak the
  Thai text once and stores the clip with the item.
- The server stores the word timings of the model recording with the item, so **Word by
  word** works at once on later attempts.

## Item selection: weakest first

For each item, the app takes the last five attempts and combines the average score with
the share of mismatches. Items with a low result and items without any attempt come up
most often. Items with `deleted_at` set or with `quality` other than `ok` are left out.

## Transcription and explanation

- The server sends every attempt to ElevenLabs and to Paxa at the same time, and stores
  both texts. Running both services on every attempt gives the data to decide later which
  service is better. A setting can switch one service off.
- The server compares each text with the item's Thai text after normalization (spaces,
  punctuation, polite particles that the user may add).
- When a text differs, the server sends the target text and the transcriptions to Claude.
  Claude returns one or two sentences about the likely error (for example: aspirated
  first consonant, wrong tone, short vowel in place of a long vowel).
- When one service fails, the app shows the result of the other service and an error mark
  for the failed one. The attempt and the score are saved in both cases.

## Word timings

The **Word by word** mode needs the start and end time of each word in both recordings.
The ElevenLabs speech-to-text response contains timestamps; the server maps those
timestamps to the words of the target phrase. The word split of the phrase comes from
Claude (stored once with the item). There is no separate alignment service.

First task of the implementation: test how well the ElevenLabs timestamps cut real Thai
phrases, with native clips and with the user's attempts, before the playback code is
written.

## Data

New table `practice_attempts`, one row for each attempt:

| Column | Content |
|---|---|
| `id`, `user_id`, `created_at` | As in the other tables; Row Level Security by `user_id`. |
| `item_id` | Reference to `vocab_items`. |
| `self_score` | 1 to 5; null until the user scores. |
| `audio_path` | Clip in the bucket `vocab-audio`; set to null when the clip is deleted. |
| `elevenlabs_text`, `paxa_text` | What each service returned. |
| `elevenlabs_match`, `paxa_match` | Boolean; null when the service failed. |
| `elevenlabs_error`, `paxa_error` | Error text when the service failed. |
| `explanation` | Claude's text for a mismatch. |
| `word_times` | Word timings of the attempt (JSON). |

Additions to `vocab_items`: the word split of a phrase and the word timings of the model
recording (JSON), and the source of a generated model clip in `native_audio_source`.

A view gives, for each item: number of attempts, average score, and match rate for each
service.

A daily job deletes attempt clips older than 30 days. The rows stay.

## Components

| Part | Location | Content |
|---|---|---|
| Android app | `practice/` (`app.thaivocab.practice`) | Practice screen, statistics screen, settings. Uses `core/` for the Supabase login, the item list and the updater. All playback modes run on the phone from the two clips and the word timings. |
| Server function | `supabase/functions/practice/` | Steps: prepare an item (model clip, word split, model word timings); process an attempt (both transcriptions, comparison, explanation, attempt word timings). |
| Database | `supabase/migrations/` | New table, view, columns and the clean-up job. |
| Build | `.github/workflows/build.yml` | Builds the practice app like the other apps. |

Secrets for the function: `ELEVENLABS_API_KEY` and `ANTHROPIC_API_KEY` (both exist),
and a new `PAXA_API_KEY`. The Paxa calls follow `paxa.py` in the repository
`thai-lesson-builder`.

## Statistics screen

- A list of items with the number of attempts, the average score and the match rate for
  each service.
- A summary at the top: how often ElevenLabs and Paxa agree with the user's own scores.
- A tap on an item opens its attempts. Each attempt can be played (while its clip
  exists) and deleted, following the rule that every thing the user creates can be
  edited and deleted by a tap on the thing itself.

## Testing

- Unit tests for the text normalization and comparison, the mapping of timestamps to
  words, and the weakness calculation.
- A manual test on the Pixel for recording and for each playback mode.
