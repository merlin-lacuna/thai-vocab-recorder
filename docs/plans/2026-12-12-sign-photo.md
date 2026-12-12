# Photo mode for signs – implementation plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** The phone recorder gets a "Voice / Photo" switch. In Photo mode the user takes or
chooses a photo of a Thai sign, taps the phrases to keep (on the photo or in a list), and
the app saves one vocab row per phrase with a cut-out of the sign.

**Architecture:** A new Supabase Edge Function `read-sign` sends the photo to Claude and
returns the phrases with their boxes (fractions of the image size). The phone shows the
choices, cuts out the chosen boxes, and saves normal `VocabEntry` rows with
`source = "phone_sign"`, `transcription = MANUAL` and `imageFile` = the cut-out. The
existing `SyncWorker` uploads the cut-out to the `vocab-handwriting` bucket and calls the
`enrich` step of `process` for romanization and meaning.

**Tech stack:** Deno + `npm:@anthropic-ai/sdk` (server), Kotlin + Jetpack Compose
(phone), `ImageDecoder` (scaling and EXIF rotation), the system camera (`TakePicture`)
and photo picker (`PickVisualMedia`).

**Design:** `docs/plans/2026-12-12-sign-photo-design.md`

**Branch:** `sign-photo` (made from `origin/claude/elegant-gates-odn9kz`, the default branch).

**Build set-up on the user's PC:** `export JAVA_HOME="$HOME/.jdks/jbr-21.0.11"` before
every Gradle command. Supabase project ref: `vazojhdllcilzbdtavww`.

---

### Task 1: Parsing of Claude's answer (server, shared)

**Files:**
- Create: `supabase/functions/_shared/sign.ts`
- Test: `supabase/functions/_shared/sign_test.ts`

**Step 1: Write the failing test**

```ts
// Run (Node 24 or later): node --test supabase/functions/_shared/
import assert from "node:assert/strict";
import { test } from "node:test";
import { cleanPhrases } from "./sign.ts";

test("keeps Thai phrases and clamps the box into the image", () => {
  const out = cleanPhrases([
    { thai: " ร้านกาแฟสด ", english: "fresh coffee shop", box: { x: 0.9, y: -0.1, w: 0.3, h: 0.2 } },
  ]);
  assert.deepEqual(out, [
    { thai: "ร้านกาแฟสด", english: "fresh coffee shop", box: { x: 0.9, y: 0, w: 0.1, h: 0.2 } },
  ]);
});

test("drops entries without Thai script, duplicates and broken boxes", () => {
  const out = cleanPhrases([
    { thai: "OPEN", english: "open", box: { x: 0, y: 0, w: 0.1, h: 0.1 } },
    { thai: "เปิด", english: "open", box: { x: 0.1, y: 0.1, w: 0.1, h: 0.1 } },
    { thai: "เปิด", english: "open", box: { x: 0.5, y: 0.5, w: 0.1, h: 0.1 } },
    { thai: "ปิด", english: "closed", box: { x: "a", y: 0, w: 0.1, h: 0.1 } },
  ]);
  assert.deepEqual(out.map((p) => p.thai), ["เปิด"]);
});

test("returns an empty list for an answer that is not a list", () => {
  assert.deepEqual(cleanPhrases(null), []);
});
```

**Step 2: Run the test to see it fail**

Run: `node --test supabase/functions/_shared/`
Expected: FAIL, `Cannot find module './sign.ts'`.

**Step 3: Write the implementation**

```ts
// Shared by the "read-sign" function and its tests: the answer format for a sign photo.

export interface Box { x: number; y: number; w: number; h: number }
export interface Phrase { thai: string; english: string; box: Box }

/** JSON schema for Claude's structured output. Box values are fractions (0–1) of the image. */
export const SIGN_SCHEMA = {
  type: "object",
  properties: {
    phrases: {
      type: "array",
      items: {
        type: "object",
        properties: {
          thai: { type: "string" },
          english: { type: "string" },
          box: {
            type: "object",
            properties: { x: { type: "number" }, y: { type: "number" }, w: { type: "number" }, h: { type: "number" } },
            required: ["x", "y", "w", "h"],
            additionalProperties: false,
          },
        },
        required: ["thai", "english", "box"],
        additionalProperties: false,
      },
    },
  },
  required: ["phrases"],
  additionalProperties: false,
};

const THAI = /[฀-๿]/;
// Math.min/max keep NaN, so a box value that is not a number stays NaN and is dropped below.
const clamp = (v: number) => Math.min(1, Math.max(0, v));

/** Keeps entries with Thai script, once per text, with the box inside the image. */
export function cleanPhrases(raw: unknown): Phrase[] {
  if (!Array.isArray(raw)) return [];
  const out: Phrase[] = [];
  const seen = new Set<string>();
  for (const p of raw) {
    const thai = String(p?.thai ?? "").trim();
    if (!THAI.test(thai) || seen.has(thai)) continue;
    const b = p.box ?? {};
    const x = clamp(Number(b.x)), y = clamp(Number(b.y));
    const w = clamp(Number(b.w)), h = clamp(Number(b.h));
    if (![x, y, w, h].every(Number.isFinite)) continue;
    seen.add(thai);
    out.push({
      thai,
      english: String(p.english ?? "").trim(),
      box: { x, y, w: Math.min(w, 1 - x), h: Math.min(h, 1 - y) },
    });
  }
  return out;
}
```

Note: `Number("a")` is `NaN`, and `Number(-0.1)` clamps to `0`. Floating-point results
such as `1 - 0.9` give `0.09999999999999998`; if the first test fails on this, round the
box values to 4 decimals in `cleanPhrases` (`Math.round(v * 1e4) / 1e4`) and keep the test.

**Step 4: Run the test to see it pass**

Run: `node --test supabase/functions/_shared/`
Expected: all tests PASS (also the existing `compare_test.ts` and `wordtimes_test.ts`).

**Step 5: Commit**

```bash
git add supabase/functions/_shared/sign.ts supabase/functions/_shared/sign_test.ts
git commit -m "sign photo: parsing of the phrases that Claude returns"
```

---

### Task 2: Edge Function `read-sign`

**Files:**
- Create: `supabase/functions/read-sign/index.ts`

**Step 1: Write the function**

Follow the pattern of `askClaude` in `supabase/functions/process/index.ts` (beta messages
call with server-side fallback and `output_config.format` = JSON schema).

```ts
// Supabase Edge Function "read-sign" (phone recorder, Photo mode).
// Design: docs/plans/2026-12-12-sign-photo-design.md
//
// Input:  POST {"image": "<base64 JPEG>"} with the user's login token.
// Output: {"phrases": [{"thai", "english", "box": {"x", "y", "w", "h"}}]}
//         Box values are fractions (0–1) of the image width and height.
// The function stores nothing.
//
// Secrets: ANTHROPIC_API_KEY. Optional: READ_MODEL (default "claude-opus-5-5"),
//   READ_EFFORT (default "medium").

import { createClient } from "npm:@supabase/supabase-js@2";
import Anthropic from "npm:@anthropic-ai/sdk";
import { cleanPhrases, SIGN_SCHEMA } from "../_shared/sign.ts";

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
}

const PROMPT = `The image is a photo of a sign, menu, label or notice in Thailand. An English
speaker who learns Thai took the photo and wants to save phrases from it as vocabulary.

Return every separate Thai phrase on the sign:
- One entry per phrase: a line or block of text with one meaning (for example a shop name,
  a product, an instruction). Do not split a phrase into single words.
- thai: the Thai script exactly as printed. Leave out entries without Thai script
  (English-only text, numbers, prices).
- english: the meaning in at most five words.
- box: the smallest rectangle around the phrase, as fractions of the image width and
  height: x and y of the top-left corner, w and h the width and height.
If the image contains no Thai text, return an empty list.`;

let anthropic: Anthropic | null = null;

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "Use POST" }, 405);
  const auth = req.headers.get("Authorization");
  if (!auth) return json({ error: "Not signed in" }, 401);

  const supabase = createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_ANON_KEY")!,
    { global: { headers: { Authorization: auth } } },
  );
  const { data: { user } } = await supabase.auth.getUser(auth.replace(/^Bearer\s+/i, ""));
  if (!user) return json({ error: "Not signed in" }, 401);

  let image: unknown;
  try {
    image = (await req.json()).image;
  } catch {
    return json({ error: "Body must be JSON" }, 400);
  }
  if (typeof image !== "string" || image.length === 0) return json({ error: "image is missing" }, 400);

  try {
    anthropic ??= new Anthropic({ timeout: 80_000, maxRetries: 1 });
    const response = await anthropic.beta.messages.create({
      model: Deno.env.get("READ_MODEL") ?? "claude-opus-5-5",
      max_tokens: 4000,
      betas: ["server-side-fallback-2026-07-01"],
      fallbacks: "default",
      output_config: {
        effort: (Deno.env.get("READ_EFFORT") ?? "medium") as "low" | "medium" | "high",
        // deno-lint-ignore no-explicit-any
        format: { type: "json_schema", schema: SIGN_SCHEMA as any },
      },
      messages: [{
        role: "user",
        content: [
          { type: "image", source: { type: "base64", media_type: "image/jpeg", data: image } },
          { type: "text", text: PROMPT },
        ],
      }],
    });
    if (response.stop_reason === "refusal") throw new Error("Claude declined the request");
    if (response.stop_reason === "max_tokens") throw new Error("Claude answer was cut off");
    let text = "";
    for (const block of response.content) if (block.type === "text") text += block.text;
    return json({ phrases: cleanPhrases(JSON.parse(text).phrases) });
  } catch (e) {
    return json({ error: e instanceof Error ? e.message : String(e) }, 502);
  }
});
```

**Step 2: Deploy**

Run (from the repository folder, in Git Bash):
`npx --yes supabase functions deploy read-sign --project-ref vazojhdllcilzbdtavww`
Expected: `Deployed Functions on project vazojhdllcilzbdtavww: read-sign`.

**Step 3: Check the function without a login**

Run: `curl -s -X POST https://vazojhdllcilzbdtavww.supabase.co/functions/v1/read-sign -d '{}'`
Expected: HTTP 401 (the gateway or the function refuses a call without a token).
The test with a real photo happens on the phone in Task 8.

**Step 4: Commit**

```bash
git add supabase/functions/read-sign/index.ts
git commit -m "sign photo: Edge Function read-sign"
```

---

### Task 3: Phrase model, answer parsing and crop rectangle (phone, pure Kotlin)

**Files:**
- Create: `app/src/main/java/app/thaivocab/recorder/sign/SignPhrases.kt`
- Test: `app/src/test/java/app/thaivocab/recorder/sign/SignPhrasesTest.kt`
- Modify: `app/build.gradle.kts` (dependencies block)

**Step 1: Add the real org.json library for unit tests**

In `app/build.gradle.kts`, under `testImplementation("junit:junit:4.13.2")`, add:

```kotlin
    // The Android unit-test jar contains org.json as empty stubs. This is the real library.
    testImplementation("org.json:json:20240303")
```

**Step 2: Write the failing test**

```kotlin
package app.thaivocab.recorder.sign

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class SignPhrasesTest {
    @Test fun parsesPhrases() {
        val json = JSONObject(
            """{"phrases":[{"thai":"เปิด","english":"open","box":{"x":0.1,"y":0.2,"w":0.3,"h":0.1}}]}"""
        )
        assertEquals(listOf(SignPhrase("เปิด", "open", SignBox(0.1f, 0.2f, 0.3f, 0.1f))), parsePhrases(json))
    }

    @Test fun missingListGivesEmptyList() {
        assertEquals(emptyList<SignPhrase>(), parsePhrases(JSONObject("{}")))
    }

    @Test fun cropAddsMarginOfQuarterBoxHeight() {
        // Box 200 x 40 px at (100, 100) in a 1000 x 1000 image; margin 10 px on each side.
        val r = cropRect(SignBox(0.1f, 0.1f, 0.2f, 0.04f), 1000, 1000)
        assertEquals(PixelRect(90, 90, 310, 150), r)
    }

    @Test fun cropStaysInsideImage() {
        val r = cropRect(SignBox(0.95f, 0.95f, 0.05f, 0.05f), 1000, 500)
        assertEquals(1000, r.right)
        assertEquals(500, r.bottom)
    }

    @Test fun emptyBoxGivesAtLeastOnePixel() {
        val r = cropRect(SignBox(1f, 1f, 0f, 0f), 100, 100)
        assertEquals(true, r.right > r.left && r.bottom > r.top)
    }
}
```

**Step 3: Run the test to see it fail**

Run: `./gradlew :app:testDebugUnitTest --tests "app.thaivocab.recorder.sign.*"`
Expected: FAIL, compilation errors (`SignPhrase` and the functions do not exist).

**Step 4: Write the implementation**

```kotlin
package app.thaivocab.recorder.sign

import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.floor

/** A rectangle as fractions (0–1) of the image width and height. */
data class SignBox(val x: Float, val y: Float, val w: Float, val h: Float)

/** One phrase on a sign, as the "read-sign" server function returns it. */
data class SignPhrase(val thai: String, val english: String, val box: SignBox)

data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** The phrases in the answer of "read-sign". */
fun parsePhrases(json: JSONObject): List<SignPhrase> {
    val list = json.optJSONArray("phrases") ?: return emptyList()
    return (0 until list.length()).map { i ->
        val p = list.getJSONObject(i)
        val b = p.getJSONObject("box")
        SignPhrase(
            thai = p.getString("thai"),
            english = p.optString("english"),
            box = SignBox(
                b.getDouble("x").toFloat(), b.getDouble("y").toFloat(),
                b.getDouble("w").toFloat(), b.getDouble("h").toFloat(),
            ),
        )
    }
}

/**
 * The pixel area of [box] in an image of [width] x [height] pixels. A margin of a quarter
 * of the box height is added on each side, so the cut-out shows the whole letters. The
 * result is inside the image and at least 1 pixel wide and high.
 */
fun cropRect(box: SignBox, width: Int, height: Int): PixelRect {
    val m = box.h * 0.25f
    val left = floor((box.x - m * height / width) * width).toInt().coerceIn(0, width - 1)
    val top = floor((box.y - m) * height).toInt().coerceIn(0, height - 1)
    val right = ceil((box.x + box.w + m * height / width) * width).toInt().coerceIn(left + 1, width)
    val bottom = ceil((box.y + box.h + m) * height).toInt().coerceIn(top + 1, height)
    return PixelRect(left, top, right, bottom)
}
```

The horizontal margin uses `m * height / width`, so the margin has the same size in
pixels on all four sides.

**Step 5: Run the test to see it pass**

Run: `./gradlew :app:testDebugUnitTest --tests "app.thaivocab.recorder.sign.*"`
Expected: PASS. If `cropAddsMarginOfQuarterBoxHeight` is off by one pixel because of
float rounding, check the numbers by hand before changing the test.

**Step 6: Commit**

```bash
git add app/build.gradle.kts app/src/main/java/app/thaivocab/recorder/sign app/src/test/java/app/thaivocab/recorder/sign
git commit -m "sign photo: phrase model, answer parsing and crop rectangle"
```

---

### Task 4: `SignReader` – load the photo and call the server

**Files:**
- Create: `app/src/main/java/app/thaivocab/recorder/sign/SignReader.kt`
- Modify: `app/src/main/res/xml/file_paths.xml`

**Step 1: Allow the camera to write into the cache folder**

In `file_paths.xml`, add under the `updates` line:

```xml
    <!-- Photos of signs from the camera, before the app reads them. -->
    <cache-path name="photos" path="photos/" />
```

**Step 2: Write `SignReader`**

```kotlin
package app.thaivocab.recorder.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Base64
import androidx.core.content.FileProvider
import app.thaivocab.core.sync.HttpException
import app.thaivocab.core.sync.Login
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Loads sign photos, sends them to the "read-sign" server function, and saves cut-outs. */
class SignReader(private val context: Context) {

    /** A new empty file for the camera, and the content URI that the camera writes to. */
    fun newCameraTarget(): Uri {
        val dir = File(context.cacheDir, "photos").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // keep only the newest photo
        val file = File(dir, "sign-${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    /**
     * The photo at [uri], at most [MAX_SIDE] pixels on the long side. ImageDecoder applies
     * the EXIF rotation, so the boxes from the server match the picture on screen.
     */
    suspend fun load(uri: Uri): Bitmap = withContext(Dispatchers.IO) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = min(1f, MAX_SIDE.toFloat() / max(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // needed for compress() and createBitmap()
        }
    }

    /** Sends [photo] to the server and returns the phrases on the sign. */
    suspend fun read(photo: Bitmap): List<SignPhrase> = withContext(Dispatchers.IO) {
        val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val body = JSONObject().put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP))
        val login = Login.get(context)
        val answer = try {
            login.api.function(login.token(), "read-sign", body, readTimeoutMs = 90_000)
        } catch (e: HttpException) {
            if (e.code != 401) throw e
            login.forget() // the access token ran out: get a new one and try once more
            login.api.function(login.token(), "read-sign", body, readTimeoutMs = 90_000)
        }
        parsePhrases(answer)
    }

    /** Saves the area of [box] in [photo] as PNG in [file]. */
    fun saveCutOut(photo: Bitmap, box: SignBox, file: File) {
        val r = cropRect(box, photo.width, photo.height)
        val cut = Bitmap.createBitmap(photo, r.left, r.top, r.right - r.left, r.bottom - r.top)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { cut.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        const val MAX_SIDE = 1600
    }
}
```

Check before you build: `Login.get`, `login.api`, `login.token()` and `login.forget()` are
in `core/src/main/java/app/thaivocab/core/sync/Login.kt`; `HttpException` is in
`core/.../sync/Supabase.kt`. If `Login.token()` throws `Login.NotLoggedIn`, the caller
shows its message.

**Step 3: Build**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

**Step 4: Commit**

```bash
git add app/src/main/res/xml/file_paths.xml app/src/main/java/app/thaivocab/recorder/sign/SignReader.kt
git commit -m "sign photo: load the photo, call read-sign, save cut-outs"
```

---

### Task 5: View model – Photo mode, sign state, saving, removing the picture

**Files:**
- Modify: `app/src/main/java/app/thaivocab/recorder/ui/MainViewModel.kt`

**Step 1: Add the state and functions**

Add near the other state flows:

```kotlin
    private val modePrefs = app.getSharedPreferences("capture_mode", Context.MODE_PRIVATE)
    private val _photoMode = MutableStateFlow(modePrefs.getBoolean("photo", false))
    /** True in Photo mode (sign photos), false in Voice mode (recording). Kept across restarts. */
    val photoMode: StateFlow<Boolean> = _photoMode.asStateFlow()

    fun setPhotoMode(value: Boolean) {
        modePrefs.edit().putBoolean("photo", value).apply()
        _photoMode.value = value
    }

    val signReader = SignReader(app)
    private val _sign = MutableStateFlow<SignState?>(null)
    /** The open sign photo, or null when the Sign screen is closed. */
    val sign: StateFlow<SignState?> = _sign.asStateFlow()

    fun openSign(uri: Uri) {
        viewModelScope.launch {
            val photo = try {
                signReader.load(uri)
            } catch (e: Exception) {
                showMessage("Cannot open the photo: ${e.message}")
                return@launch
            }
            readSign(photo)
        }
    }

    fun retrySign() {
        val photo = _sign.value?.photo ?: return
        viewModelScope.launch { readSign(photo) }
    }

    private suspend fun readSign(photo: Bitmap) {
        _sign.value = SignState(photo)
        _sign.value = try {
            val phrases = signReader.read(photo)
            SignState(photo, phrases = phrases, error = if (phrases.isEmpty()) "No Thai text found" else null)
        } catch (e: Exception) {
            SignState(photo, error = if (e is java.io.IOException && e !is HttpException) "No internet connection." else e.message)
        }.copy(reading = false)
    }

    fun toggleSignPhrase(index: Int) {
        val s = _sign.value ?: return
        _sign.value = s.copy(selected = if (index in s.selected) s.selected - index else s.selected + index)
    }

    fun closeSign() { _sign.value = null }

    /** Saves one row per chosen phrase, with a cut-out of the sign, and closes the Sign screen. */
    fun saveSign() {
        val s = _sign.value ?: return
        val dir = File(getApplication<Application>().filesDir, "handwriting") // the folder SyncWorker uses for row images
        val now = System.currentTimeMillis()
        s.selected.sorted().forEachIndexed { n, i ->
            val phrase = s.phrases[i]
            val id = UUID.randomUUID().toString()
            val file = File(dir, "$id.png")
            signReader.saveCutOut(s.photo, phrase.box, file)
            store.insert(
                VocabEntry(
                    id = id, thai = phrase.thai, alternatives = emptyList(), notes = null, audioFile = null,
                    capturedAt = now + n, updatedAt = now + n, // keeps the order of the sign in the list
                    context = contextSetting.current.value, source = "phone_sign",
                    imageFile = file.absolutePath, imagesUploaded = false,
                    transcription = Transcription.MANUAL, dirty = true, audioUploaded = false, deleted = false,
                )
            )
        }
        contextSetting.touch()
        SyncWorker.schedule(getApplication())
        _sign.value = null
    }

    /** Removes the cut-out from the word; the word itself stays. */
    fun removePicture(entry: VocabEntry) {
        entry.imageFile?.let { File(it).delete() }
        store.update(entry.copy(imageFile = null, englishImageFile = null, imagesUploaded = true, imageCleared = true))
        SyncWorker.schedule(getApplication())
    }
```

And at the end of the file (top level):

```kotlin
/** The Sign screen: the photo, the phrases from the server, and the user's choice. */
data class SignState(
    val photo: Bitmap,
    val reading: Boolean = true,
    val phrases: List<SignPhrase> = emptyList(),
    val selected: Set<Int> = emptySet(),
    val error: String? = null,
)
```

Add the imports that the compiler asks for (`android.graphics.Bitmap`, `android.net.Uri`,
`android.content.Context`, `app.thaivocab.recorder.sign.*`, `HttpException`).
`readSign` sets `reading = false` through `.copy(reading = false)` on both results.

`removePicture` does the same as `BooxViewModel.removeHandwriting` (line 135 of
`boox/src/main/java/app/thaivocab/boox/ui/BooxViewModel.kt`).

**Step 2: Build**

Run: `./gradlew :app:compileDebugKotlin`
Expected: BUILD SUCCESSFUL.

**Step 3: Commit**

```bash
git add app/src/main/java/app/thaivocab/recorder/ui/MainViewModel.kt
git commit -m "sign photo: Photo mode, sign state and saving in the view model"
```

---

### Task 6: Sign screen

**Files:**
- Create: `app/src/main/java/app/thaivocab/recorder/ui/SignScreen.kt`

**Step 1: Write the screen**

Layout, from top to bottom:

1. A top row with a close button (X) and the title "Choose phrases".
2. The photo, full width, in a `Box` with `Modifier.aspectRatio(photo.width / photo.height)`.
   A `Canvas` over the photo draws each box: blue fill (alpha 0.25) and blue border for a
   selected phrase, white border with a black outer line for the others. A
   `pointerInput { detectTapGestures { … } }` on the `Box` converts the tap to fractions
   (`offset.x / size.width`, `offset.y / size.height`), finds the boxes that contain the
   point, and toggles the smallest of them.
3. While `reading`: a `CircularProgressIndicator` and "Reading the sign…" over the photo.
4. With `error`: the message and a "Try again" button (calls `onRetry`) below the photo.
5. A list of the phrases: each row shows the Thai text (22 sp), the English meaning below,
   and a checkbox. A tap on the row toggles the phrase. Selected rows have the
   `primaryContainer` background.
6. At the bottom a full-width button "Save N phrases" (N = number of selected phrases),
   enabled when N > 0.

The whole screen scrolls (`verticalScroll`) except the Save button, which stays at the
bottom. `BackHandler(onBack = onClose)` closes the screen without saving.

```kotlin
@Composable
fun SignScreen(
    state: SignState,
    onToggle: (Int) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
)
```

The tap logic as a small pure function at the bottom of the file, so it is easy to read:

```kotlin
/** The index of the smallest box that contains the point (fractions), or null. */
fun boxAt(phrases: List<SignPhrase>, x: Float, y: Float): Int? =
    phrases.withIndex()
        .filter { (_, p) -> x in p.box.x..(p.box.x + p.box.w) && y in p.box.y..(p.box.y + p.box.h) }
        .minByOrNull { (_, p) -> p.box.w * p.box.h }
        ?.index
```

**Step 2: Add a test for `boxAt`** in `SignPhrasesTest.kt`:

```kotlin
    @Test fun tapChoosesSmallestBox() {
        val big = SignPhrase("ร้านกาแฟ", "", SignBox(0f, 0f, 1f, 1f))
        val small = SignPhrase("สด", "", SignBox(0.4f, 0.4f, 0.2f, 0.2f))
        assertEquals(1, app.thaivocab.recorder.ui.boxAt(listOf(big, small), 0.5f, 0.5f))
        assertEquals(0, app.thaivocab.recorder.ui.boxAt(listOf(big, small), 0.1f, 0.1f))
    }
```

Run: `./gradlew :app:testDebugUnitTest --tests "app.thaivocab.recorder.sign.*"`
Expected: PASS.

**Step 3: Commit**

```bash
git add app/src/main/java/app/thaivocab/recorder/ui/SignScreen.kt app/src/test/java/app/thaivocab/recorder/sign/SignPhrasesTest.kt
git commit -m "sign photo: Sign screen with boxes on the photo and a list"
```

---

### Task 7: Main screen – switch, camera and gallery buttons, cut-out in the list, Remove picture

**Files:**
- Modify: `app/src/main/java/app/thaivocab/recorder/ui/MainScreen.kt`
- Modify: `app/src/main/java/app/thaivocab/recorder/ui/Dialogs.kt`
- Modify: `app/src/main/java/app/thaivocab/recorder/ui/Previews.kt`
- Modify: `app/src/test/java/app/thaivocab/recorder/ScreenshotTest.kt`

**Step 1: `MainScreen` (the stateful function)**

- Collect `vm.photoMode` and `vm.sign`.
- Register two launchers:
  ```kotlin
  var cameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
  val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
      if (ok) cameraUri?.let(vm::openSign)
  }
  val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
      uri?.let(vm::openSign)
  }
  ```
  The camera button calls `vm.signReader.newCameraTarget().also { cameraUri = it }` and
  then `camera.launch(cameraUri!!)`. The gallery button calls
  `gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))`.
- When `sign != null`, show `SignScreen(...)` instead of `MainContent(...)`, with
  `onToggle = vm::toggleSignPhrase`, `onSave = vm::saveSign`, `onRetry = vm::retrySign`,
  `onClose = vm::closeSign`.
- Pass `photoMode`, `onPhotoModeChange = vm::setPhotoMode`, `onCameraClick` and
  `onGalleryClick` to `MainContent`.
- In the `EditDialog` call, add `onRemovePicture = { vm.removePicture(entry); editing = null }`.

**Step 2: `MainContent` and `RecordSection`**

Add the parameters with defaults (`photoMode: Boolean = false`,
`onPhotoModeChange: (Boolean) -> Unit = {}`, `onCameraClick: () -> Unit = {}`,
`onGalleryClick: () -> Unit = {}`), so `Previews.kt` keeps compiling.

In `RecordSection`:

- Above `ContextBar`, add a `SingleChoiceSegmentedButtonRow` with two buttons, "Voice"
  (icon `Icons.Filled.Mic`) and "Photo" (icon `Icons.Filled.PhotoCamera`), centred, with
  12 dp padding at the top. The switch sits above the record buttons, in reach of the
  thumb, because the record section is at the bottom of the screen.
- Hide the waveform box's waveform in Photo mode (the message text stays).
- In Photo mode, replace the row of the two `RecordButton`s with one row: a round 96 dp
  button with `Icons.Filled.PhotoCamera` (colour `Color(0xFFE53935)`, the record button
  colour), title "Photo" above it like the record buttons, and next to it a 52 dp
  `IconButton` with `Icons.Filled.PhotoLibrary` and `contentDescription = "Choose a photo"`.
- In Photo mode, the bottom row hides `NativeToggle` and the Send button and keeps Search
  and Type.

**Step 3: Cut-out in `EntryRow`**

When `entry.imageFile != null`, show the cut-out on the left of the row: a 72 dp wide,
48 dp high box with a 1 dp `outline` border, `ContentScale.Fit`, and 12 dp space to the
text. Load the bitmap as `HandwritingImage` does in
`boox/src/main/java/app/thaivocab/boox/ui/BooxScreen.kt:493-505` (key on the path and
the file length, because the file can arrive later from the server). Name the phone
version `PictureThumb`.

**Step 4: Remove picture in `EditDialog`**

Add the parameter `onRemovePicture: () -> Unit = {}` and, after the "Remove native clip"
button, the same two-tap confirm pattern:

```kotlin
                if (entry.imageFile != null) {
                    TextButton(onClick = {
                        if (confirmRemove == "picture") onRemovePicture() else confirmRemove = "picture"
                    }) {
                        Text(if (confirmRemove == "picture") "Really remove the picture?" else "Remove picture",
                            color = MaterialTheme.colorScheme.error)
                    }
                }
```

**Step 5: Screenshots**

Add `PreviewPhotoMode()` in `Previews.kt` (the list preview with `photoMode = true`) and
`@Test fun photoMode() = paparazzi.snapshot { PreviewPhotoMode() }` in `ScreenshotTest.kt`.
The switch changes the existing screenshots too, so record them again:

Run: `./gradlew :app:recordPaparazziDebug`
Then open the new PNG files in `app/src/test/snapshots/images/` and check the switch,
the camera button and the bottom row.

**Step 6: Build and test**

Run: `./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: BUILD SUCCESSFUL.

**Step 7: Commit**

```bash
git add app/src
git commit -m "sign photo: Voice/Photo switch, camera and gallery, cut-outs in the list, Remove picture"
```

---

### Task 8: Test on the Pixel

**Step 1: Install**

Run: `adb devices` (expected: one device), then
`./gradlew :app:installDebug` and `adb shell am start -n app.thaivocab.recorder/.MainActivity`.

**Step 2: Check the flow**

1. Open a photo of a Thai sign on the PC screen (for example from an image search).
2. On the phone, switch to Photo, tap the camera button, and take a photo of the screen.
3. Expected: "Reading the sign…", then boxes on the photo and a list within about 15 s.
4. Tap one box on the photo and one row in the list. Both are blue. Tap "Save 2 phrases".
5. Expected: two new rows at the top of the list, each with a cut-out. Within a minute
   each row shows romanization and meaning.
6. Tap one new row, tap "Remove picture" twice. Expected: the cut-out disappears, the
   word stays.
7. Repeat steps 2–4 with the gallery button.
8. Switch on flight mode, take a photo. Expected: "No internet connection." and a
   "Try again" button. Switch off flight mode, tap "Try again". Expected: the phrases.

Take screenshots with `adb exec-out screencap -p > sign.png` for steps 3 and 5.

**Step 3: Check the rows in the database**

With the Thai Vocab connector, `find_vocab` for one of the saved phrases. Expected:
`source = phone_sign`, `image_path` set, romanization and English filled in.

---

### Task 9: Documents

**Files:**
- Modify: `README.md` (the section about the phone app: one paragraph about Photo mode)
- Modify: `docs/plans/2026-12-12-sign-photo-design.md`: change "forced tool call" to
  "structured output (JSON schema)", "margin of 8 % on each side" to "margin of a quarter
  of the box height on each side", and "A Voice / Photo switch is at the top of the main
  screen" to "above the context labels, in the record section at the bottom of the screen".
- Modify: `CLAUDE.md`: in the list of server functions (if there is one), add `read-sign`.

**Commit:**

```bash
git add README.md CLAUDE.md docs/plans/2026-12-12-sign-photo-design.md
git commit -m "sign photo: documents"
```

Push the branch and merge it only after the user agrees.
