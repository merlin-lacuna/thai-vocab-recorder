# Photo mode for signs – design

Date: 2026-12-12. Status: approved in discussion, not built yet.

## Purpose

The phone recorder gets a second input mode. The user takes a photo of a Thai sign, or
chooses a photo from the gallery. Claude reads the sign on the server and returns the
phrases on the sign. The user taps the phrases to keep, and the app saves one vocab row
per chosen phrase, with a cut-out of the sign for that phrase.

## Decisions

| Question | Decision |
|---|---|
| How the user chooses phrases | Boxes on the photo and a list below the photo. A tap on either one selects the phrase. |
| How the user switches mode | A "Voice / Photo" switch above the context labels, in the record section at the bottom of the screen. The mode stays until the user switches back. |
| What a saved row keeps from the photo | A cut-out of the sign around the phrase. |
| How the sign is split | Phrases only (for example ร้านกาแฟสด as one choice). |
| Where the photo comes from | The camera or the gallery. |
| Where the sign is read | A new Supabase function `read-sign`, called while the user waits. |

Rejected: reading the photo later in the background `process` step (the choice then
happens away from the sign), and calling Claude from the phone (the app file would
contain the Anthropic API key). Google ML Kit cannot read Thai script on the device.

## Screen and flow

1. A "Voice / Photo" switch is above the context labels, in the record section at the
   bottom of the screen. The app stores the mode. In Photo mode the round record button
   shows a camera icon, and a small gallery button is next to it. The switch is disabled
   while a clip is being recorded. When a recorded clip is not sent yet, Photo mode shows
   the line "Unsent recording – switch to Voice to send it".
2. The camera button opens the system camera (`TakePicture`). The gallery button opens
   the system photo picker (`PickVisualMedia`). The app needs no storage permission.
3. A new full screen "Sign" shows the photo with the text "Reading the sign…" until the
   server answers.
4. The app draws a box around each phrase on the photo. Below the photo, a list shows each
   phrase in Thai with a short English meaning. A tap on a box or a list item selects the
   phrase: the box and the item turn blue. A second tap removes the selection.
5. A button "Save N phrases" saves the chosen phrases and closes the Sign screen. The
   back button closes the screen without saving.
6. The new rows appear at the top of the main list. The current context label goes onto
   each new row.
7. Each row with a cut-out shows the cut-out on the left. A tap on the row opens the edit
   window, with the extra action **Remove picture**. Text edit and **Delete** work as for
   other rows (rule in `CLAUDE.md`).

## Server function `read-sign`

- Input: `POST {"image": "<base64 JPEG>"}` with the user's login token.
- The phone scales the photo to at most 1600 pixels on the long side and applies the EXIF
  rotation before it sends the photo, so the box coordinates match the picture on screen.
- The function sends the image to Claude (`READ_MODEL`, default `claude-opus-5-5`, the
  model that reads the Boox handwriting) with structured output (JSON schema). The answer
  is:
  `phrases: [{thai, english, box: {x, y, w, h}}]`, with box values as fractions (0–1)
  of the image width and height.
- Rules in the prompt: one entry per separate phrase or line of meaning on the sign,
  Thai script exactly as printed, Thai text only (skip English-only text and numbers),
  English meaning in at most five words.
- Output: `{"phrases": [...]}`. The server stores nothing.
- Errors: 401 without a valid login, 400 for a missing image, 502 when Claude fails.
  The answer for an error is `{"error": "<text>"}`.
- Timeouts: the server waits at most 75 s for Claude and does not retry. The phone waits
  at most 90 s for the server, so the server error arrives before the phone stops waiting.

## Saving

For each chosen phrase, the phone:

1. Cuts the box out of the scaled photo, with a margin of a quarter of the box height on each side, and saves the
   cut-out as PNG in the local `handwriting/` folder (the folder for row images).
2. Creates a `VocabEntry` with the Thai text, `source = "phone_sign"`, the transcription
   status `MANUAL`, the context label, and `imageFile` = the cut-out.

`SyncWorker` already uploads `imageFile` to the `vocab-handwriting` bucket and sets
`image_path`. Because the row has Thai text and the transcription status is not
"pending", `SyncWorker` asks for the `enrich` step only, and `process` skips the
handwriting reader. The `enrich` step adds romanization and the full English meaning. For rows with
`source = "phone_sign"`, `enrich` uses its own prompt: the text was printed on a sign, so
the spelling is almost always correct, and Claude keeps the Thai text unless it is clearly
a misreading. (The prompt for recorded words tells Claude that speech recognition often
misspells words.)
The Boox app also shows the cut-out, because the Boox app already displays `image_path`.

The `source` column has no list of allowed values, so the database needs no change.

## Errors

- No internet or a server error: the Sign screen shows the message over the photo with a
  "Try again" button. The photo stays until the user tries again or closes the screen.
- No Thai text on the photo: the screen shows "No Thai text found".

## Tests

- Server: a Deno test for the parsing of the tool answer, and a manual call of
  `read-sign` with three sign photos.
- Phone: a unit test for the box-to-pixel crop with margin and edge clamping.
- On the Pixel: install the build over USB, take a photo of a sign on the PC screen,
  save two phrases, and check that the rows get romanization and meaning.
