# Pronunciation Practice App Implementation Plan

> **For Claude:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Build a fourth Android app, `practice/`, in which the user records a word or phrase from `vocab_items`, compares the recording with a model recording by ear, scores the attempt from 1 to 5, and then sees what ElevenLabs and Paxa transcribed.

**Architecture:** The Android app talks only to Supabase. A new Edge Function `practice` prepares the model recording of an item (Paxa text-to-speech when the item has no native clip) and processes each attempt (ElevenLabs and Paxa speech-to-text in parallel, text comparison, Claude explanation for a mismatch, word timings). The phone decodes both clips to PCM and builds every playback mode locally.

**Tech Stack:** Kotlin, Jetpack Compose, `core/` module (plain `HttpURLConnection`, `org.json`), Paparazzi; Supabase (PostgreSQL, Storage, Edge Functions on Deno, TypeScript); ElevenLabs Scribe; Paxa STT and TTS; Anthropic SDK.

**Design:** `docs/plans/2026-12-12-practice-app-design.md`. Read the design first.

**Rules of this repository (from `CLAUDE.md`):**

- Gradle needs JDK 17 or newer: `export JAVA_HOME="$HOME/.jdks/jbr-21.0.11"`.
- A change in `core/` affects all apps: build `:app`, `:boox`, `:quiz` and `:practice`.
- Database changes: add a new file in `supabase/migrations/`; never edit an applied file.
- Every thing the user can create must be editable and deletable by a tap on the thing itself.
- Comments and messages use plain international English and mechanical terms.

**Branch:** create `practice-app` from `claude/elegant-gates-odn9kz` (the default branch of this repository) before Task 1:

```bash
git checkout -b practice-app
```

**Test data on this computer:**

- Native clips with Thai text: `C:/Users/crypt/Documents/_3_PERSONAL/_THAI_LEARNING/thai-tone-coach/CreamyCoconut_LineSamples/CC*/` (`<name>.mp3` + `<name>.json` with `thai`, `romanization`, `english`).
- The user's own recordings of the same phrases: `.../thai-tone-coach/app/backend/data/attempts/`.

---

## Changes after Task 1 (2026-12-12)

Task 1 is done; the results are in `2026-12-12-practice-app-stt-findings.md`. The user
accepted these changes. Where a task below differs, this section is correct.

- **Word split and word timings come from Paxa.** Paxa returns whole Thai words with
  times. `prepare` transcribes the model recording with Paxa; when the text is the item's
  text, the Paxa words become `word_split` and their times become `native_word_times`.
  Otherwise `word_split` holds the whole text as one entry, and the app offers no "Word by
  word" playback for the item. There is no Claude call for the word split.
- **Attempt word timings:** the Paxa words when Paxa heard the target text; otherwise the
  ElevenLabs characters; otherwise the Paxa words of the different text. One function,
  `wordTimes(words, pieces)`, handles characters and words.
- **The comparison treats the repetition mark `ๆ` as the repeated word.**
- **Paxa limits the user's current plan to 10 requests per minute.** `paxaStt` waits and
  tries again after a 429 answer, at most three tries.
- **Tests run on Node 24, not Deno** (Deno is not installed):
  `node --test supabase/functions/_shared/compare_test.ts supabase/functions/_shared/wordtimes_test.ts`.
  The test script runs with `node scripts/stt_spike.ts <clips>`.
- Tasks 1 to 5 are done (commits `22af926`, `46a5f79`). The deploy (Task 5, Step 5) is open.

---

## Phase 1: Check the timestamps (decision gate)

### Task 1: Timestamp test script

The "Word by word" button needs word timings from ElevenLabs. This task measures the quality of those timings on real clips **before** any playback code exists.

**Files:**
- Create: `supabase/functions/_shared/stt.ts`
- Create: `scripts/stt_spike.ts`

**Step 1: Check the tools**

Run: `deno --version`
Expected: a version line. If the command is missing: `winget install DenoLand.Deno`, then open a new shell.

Run: `echo ${ELEVENLABS_API_KEY:+set} ${PAXA_API_KEY:+set}`
Expected: `set set`. `PAXA_API_KEY` is an environment variable on this computer (the lesson builder uses it). If `ELEVENLABS_API_KEY` is missing, stop and ask the user for the place of the key; never print a key.

**Step 2: Write `supabase/functions/_shared/stt.ts`**

```ts
// Speech-to-text clients for the "practice" function and for scripts/stt_spike.ts.

export interface TimedPiece { text: string; start: number; end: number }
export interface SttResult { text: string; pieces: TimedPiece[] }

/** ElevenLabs Scribe. `pieces` holds one entry for each character (spaces removed). */
export async function elevenlabsStt(audio: Blob, apiKey: string, model = "scribe_v1"): Promise<SttResult> {
  const form = new FormData();
  form.append("model_id", model);
  form.append("language_code", "tha");
  form.append("tag_audio_events", "false");
  form.append("timestamps_granularity", "character");
  form.append("file", audio, "clip.wav");
  const res = await fetch("https://api.elevenlabs.io/v1/speech-to-text", {
    method: "POST", headers: { "xi-api-key": apiKey }, body: form, signal: AbortSignal.timeout(45_000),
  });
  const body = await res.text();
  if (!res.ok) throw new Error(`ElevenLabs ${res.status}: ${body.slice(0, 300)}`);
  const json = JSON.parse(body);
  const pieces: TimedPiece[] = [];
  for (const w of json.words ?? []) {
    if (w.type && w.type !== "word") continue;
    for (const c of w.characters ?? [{ text: w.text, start: w.start, end: w.end }]) {
      if (c.text.trim()) pieces.push({ text: c.text, start: c.start, end: c.end });
    }
  }
  return { text: (json.text ?? "").trim(), pieces };
}

/** Paxa speech-to-text. `pieces` holds one entry for each word that Paxa returns. */
export async function paxaStt(audio: Blob, apiKey: string, model = "paxa-stt-lite-v1-preview"): Promise<SttResult> {
  const form = new FormData();
  form.append("audio", audio, "clip.wav");
  form.append("model", model);
  form.append("timestamps", "word");
  form.append("language", "th");
  const res = await fetch("https://api.paxalabs.com/v1/stt", {
    method: "POST", headers: { Authorization: `Bearer ${apiKey}` }, body: form, signal: AbortSignal.timeout(45_000),
  });
  const body = await res.text();
  if (!res.ok) throw new Error(`Paxa ${res.status}: ${body.slice(0, 300)}`);
  const json = JSON.parse(body);
  if (json.title && json.text === undefined) throw new Error(`Paxa: ${json.title}`);
  // deno-lint-ignore no-explicit-any
  const pieces = (json.words ?? []).map((w: any) => ({ text: w.text ?? w.word ?? "", start: w.start, end: w.end }));
  return { text: (json.text ?? "").trim(), pieces };
}
```

The field names of the Paxa answer (`words`, `text`/`word`, `start`, `end`) are an assumption. `scripts/stt_spike.ts` prints the raw answer once; correct `paxaStt` to the real names. The Python client `src/lesson_builder/paxa.py` and its callers in the repository `thai-lesson-builder` show the same API.

**Step 3: Write `scripts/stt_spike.ts`**

```ts
// Sends clips to ElevenLabs and Paxa and prints the text and the timings.
// Run: deno run -A scripts/stt_spike.ts <clip> [<clip> ...]
import { elevenlabsStt, paxaStt } from "../supabase/functions/_shared/stt.ts";

for (const path of Deno.args) {
  const audio = new Blob([await Deno.readFile(path)]);
  console.log(`\n=== ${path}`);
  const jsonPath = path.replace(/\.[^.]+$/, ".json");
  try { console.log("target:", JSON.parse(await Deno.readTextFile(jsonPath)).thai); } catch { /* an attempt clip has no JSON file */ }
  for (const [name, call] of [
    ["elevenlabs", () => elevenlabsStt(audio, Deno.env.get("ELEVENLABS_API_KEY")!)],
    ["paxa", () => paxaStt(audio, Deno.env.get("PAXA_API_KEY")!)],
  ] as const) {
    try {
      const r = await call();
      console.log(`${name}: ${r.text}`);
      console.log(r.pieces.map((p) => `${p.text}[${p.start.toFixed(2)}-${p.end.toFixed(2)}]`).join(" "));
    } catch (e) { console.log(`${name}: FAILED ${e}`); }
  }
}
```

**Step 4: Run the script on 6 native clips and 6 attempt clips**

Choose 3 short phrases (2 to 3 words) and 3 long phrases (6 or more words) from `CreamyCoconut_LineSamples`, and 6 files from `data/attempts`.

Run: `deno run -A scripts/stt_spike.ts <12 paths>`

**Step 5: Judge the result and write it down**

Create `docs/plans/2026-12-12-practice-app-stt-findings.md` with one table row for each clip: target text, both transcriptions, and whether the character times rise steadily over the whole clip (good) or bunch at one point (bad).

**Step 6: STOP and report to the user**

Report: (a) do the ElevenLabs character times cover each phrase evenly; (b) which service returned the target text more often on the native clips. If the ElevenLabs times are unusable, the "Word by word" mode needs a new decision from the user (the design names a Python alignment service as the alternative). Continue with Phase 2 only after the user answers.

**Step 7: Commit**

```bash
git add supabase/functions/_shared/stt.ts scripts/stt_spike.ts docs/plans/2026-12-12-practice-app-stt-findings.md
git commit -m "practice: speech-to-text clients and timestamp test"
```

---

## Phase 2: Server

### Task 2: Database migration

**Files:**
- Create: `supabase/migrations/20261212130000_practice.sql`

**Step 1: Write the migration**

```sql
-- Pronunciation practice app (practice/). Design: docs/plans/2026-12-12-practice-app-design.md
--
-- practice_attempts: one row for each attempt. The app inserts the row with audio_path;
--   the Edge Function "practice" fills in the transcriptions; the app sets self_score.
-- Attempt clips: "<user id>/practice/<attempt id>.wav" in the bucket "vocab-audio".
--   The function deletes clips older than 30 days and sets audio_path to null.

create table if not exists public.practice_attempts (
    id                uuid primary key default gen_random_uuid(),
    user_id           uuid not null default auth.uid() references auth.users (id) on delete cascade,
    item_id           uuid not null references public.vocab_items (id) on delete cascade,
    created_at        timestamptz not null default now(),
    self_score        smallint check (self_score between 1 and 5),
    audio_path        text,
    elevenlabs_text   text,
    elevenlabs_match  boolean,
    elevenlabs_error  text,
    paxa_text         text,
    paxa_match        boolean,
    paxa_error        text,
    explanation       text,
    word_times        jsonb          -- [[start, end], ...] one pair for each word of the item
);

create index if not exists practice_attempts_item on public.practice_attempts (user_id, item_id, created_at desc);

alter table public.practice_attempts enable row level security;

drop policy if exists "own practice attempts" on public.practice_attempts;
create policy "own practice attempts" on public.practice_attempts
    for all to authenticated
    using (user_id = auth.uid())
    with check (user_id = auth.uid());

-- Word split of a phrase (["ไป", "กิน", "ข้าว"]) and the word timings of the model
-- recording ([[start, end], ...]). Both are written once by the "practice" function.
alter table public.vocab_items add column if not exists word_split jsonb;
alter table public.vocab_items add column if not exists native_word_times jsonb;

-- Views store their own column names: recreate the view that lists all columns.
drop view if exists public.vocab_active;
create view public.vocab_active with (security_invoker = true) as
    select * from public.vocab_items
    where deleted_at is null and quality = 'ok';

-- Statistics for each item. "recent" columns use the last five scored attempts.
create or replace view public.practice_stats with (security_invoker = true) as
    with ranked as (
        select a.*, row_number() over (partition by a.item_id order by a.created_at desc) as n
        from public.practice_attempts a
        where a.self_score is not null
    )
    select item_id,
           count(*)                                                    as attempts,
           round(avg(self_score), 2)                                   as avg_score,
           round(avg(self_score) filter (where n <= 5), 2)             as recent_score,
           count(*) filter (where elevenlabs_match)                    as elevenlabs_matches,
           count(*) filter (where elevenlabs_match is not null)        as elevenlabs_checked,
           count(*) filter (where paxa_match)                          as paxa_matches,
           count(*) filter (where paxa_match is not null)              as paxa_checked,
           count(*) filter (where n <= 5 and (elevenlabs_match is false or paxa_match is false)) as recent_mismatches,
           count(*) filter (where n <= 5)                              as recent_attempts,
           max(created_at)                                             as last_attempt_at
    from ranked
    group by item_id;
```

**Step 2: Check the SQL against a local database**

Run: `supabase db reset` (needs Docker Desktop running; the Supabase CLI applies every migration in order).
Expected: the command ends with "Finished supabase db reset". If Docker or the CLI is missing, skip this step and say so in the commit message.

**Step 3: Commit**

```bash
git add supabase/migrations/20261212130000_practice.sql
git commit -m "practice: table practice_attempts, view practice_stats, word columns"
```

The hosted database receives the migration through the GitHub integration when the branch is merged into the production branch (Task 15).

### Task 3: Text comparison

**Files:**
- Create: `supabase/functions/_shared/compare.ts`
- Test: `supabase/functions/_shared/compare_test.ts`

**Step 1: Write the failing test**

```ts
import { assertEquals } from "jsr:@std/assert@1";
import { normalize, sameText } from "./compare.ts";

Deno.test("normalize removes spaces and punctuation", () => {
  assertEquals(normalize(" ไป กิน ข้าว! "), "ไปกินข้าว");
});

Deno.test("same text matches in spite of spaces", () => {
  assertEquals(sameText("ไปกินข้าว", "ไป กิน ข้าว"), true);
});

Deno.test("a polite particle that the speaker adds is ignored", () => {
  assertEquals(sameText("ขอบคุณ", "ขอบคุณครับ"), true);
});

Deno.test("a polite particle that belongs to the target must be heard", () => {
  assertEquals(sameText("ขอบคุณครับ", "ขอบคุณ"), false);
});

Deno.test("a different word is a mismatch", () => {
  assertEquals(sameText("ไก่", "ไข่"), false);
});

Deno.test("an empty transcription is a mismatch", () => {
  assertEquals(sameText("ไก่", ""), false);
});
```

**Step 2: Run the test to verify that it fails**

Run: `deno test supabase/functions/_shared/compare_test.ts`
Expected: FAIL, module `./compare.ts` not found.

**Step 3: Write the implementation**

```ts
// Comparison of a transcription with the Thai text of an item.

const PARTICLES = ["ครับ", "คับ", "ค่ะ", "คะ", "ค้าบ"];

/** Removes spaces, punctuation and Latin letters; keeps Thai letters, marks and digits. */
export function normalize(text: string): string {
  return text.normalize("NFC").replace(/[^\u0E00-\u0E7F0-9]/g, "");
}

function withoutParticle(text: string): string {
  for (const p of PARTICLES) if (text.endsWith(p) && text.length > p.length) return text.slice(0, -p.length);
  return text;
}

/** True when [heard] is the target text. A polite particle after the target is allowed. */
export function sameText(target: string, heard: string): boolean {
  const t = normalize(target);
  const h = normalize(heard);
  if (!t || !h) return false;
  return h === t || withoutParticle(h) === t;
}
```

**Step 4: Run the test to verify that it passes**

Run: `deno test supabase/functions/_shared/compare_test.ts`
Expected: 6 passed.

**Step 5: Commit**

```bash
git add supabase/functions/_shared/compare.ts supabase/functions/_shared/compare_test.ts
git commit -m "practice: comparison of a transcription with the target text"
```

### Task 4: Word timings from character timings

Adapt this task to the findings of Task 1 if the shape of the ElevenLabs answer differs.

**Files:**
- Create: `supabase/functions/_shared/wordtimes.ts`
- Test: `supabase/functions/_shared/wordtimes_test.ts`

**Step 1: Write the failing test**

```ts
import { assertEquals } from "jsr:@std/assert@1";
import { wordTimes } from "./wordtimes.ts";

// One piece for each character, 0.1 s each.
const pieces = (text: string) => [...text].map((c, i) => ({ text: c, start: i / 10, end: (i + 1) / 10 }));

Deno.test("exact transcription: each word gets the times of its own characters", () => {
  assertEquals(wordTimes(["ไป", "กิน"], pieces("ไปกิน")), [[0, 0.2], [0.2, 0.5]]);
});

Deno.test("different transcription: words share the time by their length", () => {
  // target 2 + 3 characters, heard 10 characters -> cut after 40 %
  assertEquals(wordTimes(["ไป", "กิน"], pieces("กขคงจฉชซฌญ")), [[0, 0.4], [0.4, 1]]);
});

Deno.test("a single word covers the whole speech", () => {
  assertEquals(wordTimes(["ไก่"], pieces("ไข่")), [[0, 0.3]]);
});

Deno.test("no pieces gives null", () => {
  assertEquals(wordTimes(["ไก่"], []), null);
});
```

**Step 2: Run the test to verify that it fails**

Run: `deno test supabase/functions/_shared/wordtimes_test.ts`
Expected: FAIL, module not found.

**Step 3: Write the implementation**

```ts
import { normalize } from "./compare.ts";
import type { TimedPiece } from "./stt.ts";

/**
 * Start and end time of each target word in a recording, from the timed characters of a
 * transcription. The words share the characters by their length in the target text, so
 * the result is exact for a correct transcription and proportional for a wrong one.
 * Returns null when the transcription has no timed characters.
 */
export function wordTimes(words: string[], pieces: TimedPiece[]): [number, number][] | null {
  const chars = pieces.flatMap((p) => {
    const n = [...normalize(p.text)].length;
    return Array.from({ length: n }, (_, i) => ({
      start: p.start + ((p.end - p.start) * i) / n,
      end: p.start + ((p.end - p.start) * (i + 1)) / n,
    }));
  });
  if (!chars.length || !words.length) return null;
  const lengths = words.map((w) => [...normalize(w)].length);
  const total = lengths.reduce((a, b) => a + b, 0);
  const round = (x: number) => Math.round(x * 1000) / 1000;
  const result: [number, number][] = [];
  let done = 0;
  for (const len of lengths) {
    const from = Math.min(chars.length - 1, Math.round((done / total) * chars.length));
    done += len;
    const to = Math.max(from + 1, Math.round((done / total) * chars.length));
    result.push([round(chars[from].start), round(chars[Math.min(to, chars.length) - 1].end)]);
  }
  return result;
}
```

**Step 4: Run the test to verify that it passes**

Run: `deno test supabase/functions/_shared/wordtimes_test.ts`
Expected: 4 passed.

**Step 5: Commit**

```bash
git add supabase/functions/_shared/wordtimes.ts supabase/functions/_shared/wordtimes_test.ts
git commit -m "practice: word timings from the timed characters of a transcription"
```

### Task 5: Edge Function `practice`

**Files:**
- Create: `supabase/functions/practice/index.ts`
- Read first: `supabase/functions/process/index.ts` (same login handling, same `askClaude` pattern with a JSON schema).

**Step 1: Write the function**

Input: `POST {"action": "prepare" | "attempt" | "cleanup", "item_id"?: uuid, "attempt_id"?: uuid}` with the user's login token. The function works with the caller's own permissions (Row Level Security), like `process`.

Secrets: `ELEVENLABS_API_KEY`, `ANTHROPIC_API_KEY` (both exist), `PAXA_API_KEY` (new). Optional: `PAXA_TTS_MODEL` (default `paxa-tts-flash-v2`), `PAXA_TTS_VOICE` (default `kaprao`, the male Thai voice, because the user is male and the Overlay mode works best with a similar voice), `PAXA_STT_MODEL`, `CLAUDE_MODEL` (default `claude-sonnet-5-5`).

```ts
import { createClient, SupabaseClient } from "npm:@supabase/supabase-js@2";
import Anthropic from "npm:@anthropic-ai/sdk";
import { sameText } from "../_shared/compare.ts";
import { elevenlabsStt, paxaStt, SttResult } from "../_shared/stt.ts";
import { wordTimes } from "../_shared/wordtimes.ts";

const BUCKET = "vocab-audio";
const KEEP_DAYS = 30;
// deno-lint-ignore no-explicit-any
type Row = Record<string, any>;

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

function secret(name: string): string {
  const v = Deno.env.get(name);
  if (!v) throw new Error(`${name} is not set in Supabase secrets`);
  return v;
}

async function download(db: SupabaseClient, path: string): Promise<Blob> {
  const { data, error } = await db.storage.from(BUCKET).download(path);
  if (error || !data) throw new Error(`Cannot read audio: ${error?.message ?? "not found"}`);
  return data;
}

async function paxaSpeak(text: string): Promise<{ audio: Blob; source: string }> {
  const model = Deno.env.get("PAXA_TTS_MODEL") ?? "paxa-tts-flash-v2";
  const voice = Deno.env.get("PAXA_TTS_VOICE") ?? "kaprao";
  const res = await fetch("https://api.paxalabs.com/v1/tts", {
    method: "POST",
    headers: { Authorization: `Bearer ${secret("PAXA_API_KEY")}`, "Content-Type": "application/json" },
    body: JSON.stringify({ text, voice, model, format: "wav", sample_rate: 44100, speed: 1.0, language: "th" }),
    signal: AbortSignal.timeout(60_000),
  });
  if (!res.ok) throw new Error(`Paxa ${res.status}: ${(await res.text()).slice(0, 300)}`);
  return { audio: await res.blob(), source: `paxa:${model}:${voice}` };
}

let anthropic: Anthropic | null = null;
async function askClaude(prompt: string, schema: unknown): Promise<Row> {
  anthropic ??= new Anthropic({ apiKey: secret("ANTHROPIC_API_KEY") });
  // Same call shape as askClaude in ../process/index.ts: copy the request options
  // (model, effort, structured output with `schema`) from that function.
  // Returns the parsed JSON object.
  throw new Error("copy the body from ../process/index.ts askClaude");
}

const SPLIT_SCHEMA = {
  type: "object",
  properties: { words: { type: "array", items: { type: "string" } } },
  required: ["words"], additionalProperties: false,
};
const EXPLAIN_SCHEMA = {
  type: "object",
  properties: { explanation: { type: "string" } },
  required: ["explanation"], additionalProperties: false,
};

async function splitWords(thai: string): Promise<string[]> {
  const r = await askClaude(
    `Split this Thai phrase into its words. Return the words in order; joined together they must give the phrase exactly, without spaces.\n\n${thai}`,
    SPLIT_SCHEMA,
  );
  const words: string[] = r.words.map((w: string) => w.trim()).filter(Boolean);
  return words.join("") === thai.replace(/\s/g, "") ? words : [thai];
}

/** Model clip, word split and model word timings of one item. Each part is made once. */
async function prepare(db: SupabaseClient, item: Row): Promise<Row> {
  const update: Row = {};
  let clip: Blob | null = null;
  if (!item.native_audio_path) {
    const spoken = await paxaSpeak(item.thai);
    const path = `${item.user_id}/native/${item.id}.wav`;
    const { error } = await db.storage.from(BUCKET).upload(path, spoken.audio, { contentType: "audio/wav", upsert: true });
    if (error) throw new Error(`Cannot save model audio: ${error.message}`);
    Object.assign(update, { native_audio_path: path, native_audio_source: spoken.source });
    clip = spoken.audio;
  }
  const words: string[] = item.word_split ?? (item.entry_type === "phrase" ? await splitWords(item.thai) : [item.thai]);
  if (!item.word_split) update.word_split = words;
  if (!item.native_word_times && words.length > 1) {
    clip ??= await download(db, item.native_audio_path);
    const stt = await elevenlabsStt(clip, secret("ELEVENLABS_API_KEY"));
    update.native_word_times = wordTimes(words, stt.pieces);
  }
  if (!Object.keys(update).length) return item;
  const { data, error } = await db.from("vocab_items").update(update).eq("id", item.id).select().single();
  if (error) throw new Error(error.message);
  return data;
}

async function explain(target: Row, heard: string[]): Promise<string> {
  const r = await askClaude(
    `A learner of Thai (native English speaker, male) tried to say:\n${target.thai} (${target.romanization ?? ""}) = ${target.english ?? ""}\n\n` +
    `Speech recognition heard:\n${heard.map((h) => `- ${h || "(nothing)"}`).join("\n")}\n\n` +
    `From the difference, name the most likely pronunciation error in one or two short sentences: ` +
    `which consonant, vowel length, final sound or tone the learner probably produced in place of the correct one. ` +
    `Use Paiboon+ romanization for sounds. Plain English. No praise.`,
    EXPLAIN_SCHEMA,
  );
  return r.explanation.trim();
}

/** Both transcriptions, the comparison, the explanation and the word timings of one attempt. */
async function attempt(db: SupabaseClient, row: Row): Promise<Row> {
  const { data: item } = await db.from("vocab_items").select("*").eq("id", row.item_id).single();
  const clip = await download(db, row.audio_path);
  const [el, px] = await Promise.allSettled([
    elevenlabsStt(clip, secret("ELEVENLABS_API_KEY")),
    paxaStt(clip, secret("PAXA_API_KEY"), Deno.env.get("PAXA_STT_MODEL") ?? undefined),
  ]);
  const update: Row = {};
  const heard: string[] = [];
  const fill = (name: string, r: PromiseSettledResult<SttResult>) => {
    if (r.status === "fulfilled") {
      update[`${name}_text`] = r.value.text;
      update[`${name}_match`] = sameText(item.thai, r.value.text);
      update[`${name}_error`] = null;
      if (!update[`${name}_match`]) heard.push(r.value.text);
    } else {
      update[`${name}_error`] = String(r.reason).slice(0, 300);
    }
  };
  fill("elevenlabs", el);
  fill("paxa", px);
  const words: string[] = item.word_split ?? [item.thai];
  if (el.status === "fulfilled") update.word_times = wordTimes(words, el.value.pieces);
  if (heard.length) {
    try { update.explanation = await explain(item, heard); } catch (e) { console.error("explain:", e); }
  }
  const { data, error } = await db.from("practice_attempts").update(update).eq("id", row.id).select().single();
  if (error) throw new Error(error.message);
  return data;
}

/** Deletes the caller's attempt clips that are older than KEEP_DAYS. The rows stay. */
async function cleanup(db: SupabaseClient): Promise<number> {
  const before = new Date(Date.now() - KEEP_DAYS * 86_400_000).toISOString();
  const { data: old } = await db.from("practice_attempts")
    .select("id, audio_path").not("audio_path", "is", null).lt("created_at", before).limit(500);
  if (!old?.length) return 0;
  await db.storage.from(BUCKET).remove(old.map((r) => r.audio_path));
  await db.from("practice_attempts").update({ audio_path: null }).in("id", old.map((r) => r.id));
  return old.length;
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "Use POST" }, 405);
  const auth = req.headers.get("Authorization");
  if (!auth) return json({ error: "Not signed in" }, 401);
  let body: Row;
  try { body = await req.json(); } catch { return json({ error: "Body must be JSON" }, 400); }
  const db = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_ANON_KEY")!,
    { global: { headers: { Authorization: auth } } });
  try {
    if (body.action === "prepare") {
      const { data: item } = await db.from("vocab_items").select("*").eq("id", body.item_id).maybeSingle();
      if (!item) return json({ error: "Item not found" }, 404);
      if (!item.thai) return json({ error: "Item has no Thai text" }, 400);
      return json(await prepare(db, item));
    }
    if (body.action === "attempt") {
      const { data: row } = await db.from("practice_attempts").select("*").eq("id", body.attempt_id).maybeSingle();
      if (!row) return json({ error: "Attempt not found" }, 404);
      if (!row.audio_path) return json({ error: "Attempt has no audio" }, 400);
      return json(await attempt(db, row));
    }
    if (body.action === "cleanup") return json({ deleted: await cleanup(db) });
    return json({ error: "Unknown action" }, 400);
  } catch (e) {
    return json({ error: String(e).slice(0, 300) }, 500);
  }
});
```

Replace the body of `askClaude` with the working call from `supabase/functions/process/index.ts` (same model option, effort option and structured-output option). Do not invent API options.

The design names a "daily job" for the 30-day clean-up. This plan uses the action `cleanup` instead: the app calls the action once a day when it opens (Task 12). The result is the same for one user, and the server needs no timer and no service key.

**Step 2: Type-check**

Run: `deno check supabase/functions/practice/index.ts`
Expected: no errors.

**Step 3: Run all function tests**

Run: `deno test supabase/functions/_shared/`
Expected: 10 passed.

**Step 4: Commit**

```bash
git add supabase/functions/practice/index.ts
git commit -m "practice: Edge Function with the actions prepare, attempt and cleanup"
```

**Step 5: Deploy to the hosted project (needs the user's go-ahead)**

Ask the user before this step: the deploy changes the live Supabase project.

```bash
supabase secrets set PAXA_API_KEY="$PAXA_API_KEY"
supabase functions deploy practice
```

The migration of Task 2 must be applied first (SQL Editor, or the merge in Task 15). Test with one item id and the user's login token; expected: the item row with `native_audio_path` set.

---

## Phase 3: Shared Android code

### Task 6: Move the login code from the quiz app to `core/`

`QuizApi` holds the sign-in and the access-token cache. The practice app needs the same code.

**Files:**
- Create: `core/src/main/java/app/thaivocab/core/sync/Login.kt`
- Modify: `quiz/src/main/java/app/thaivocab/quiz/QuizApi.kt`

**Step 1: Create `Login.kt`**

Move these members out of `QuizApi` without a change in behaviour: `signIn`, `signOut`, `keep`, `token`, the fields `lock`, `accessToken`, `accessUntil`, the property `api`, and the class `NotLoggedIn`. Add `fun forget() { accessToken = null }` for the 401 case.

```kotlin
package app.thaivocab.core.sync

/**
 * Login for the apps that call Supabase directly (quiz, practice). The refresh token is
 * saved in SupabaseConfig; the short-lived access token is kept in memory only.
 */
class Login private constructor(context: Context) {
    val config = SupabaseConfig.get(context)
    val api get() = config.state.value.let { SupabaseApi(it.url, it.apiKey) }
    // ... moved members ...
    class NotLoggedIn : Exception("Please log in again.")
    companion object { /* same singleton pattern as QuizApi.get */ }
}
```

**Step 2: Change `QuizApi` to use `Login`**

`QuizApi` keeps `labels`, `practice`, `question`, `answer`, `registerPush`, the settings and `call`. Replace `token()` with `login.token()`, `signIn`/`signOut` with calls to `login`, and `QuizApi.NotLoggedIn` with `Login.NotLoggedIn` in `QuizViewModel.kt`.

**Step 3: Build and test**

Run: `./gradlew --no-daemon :core:testDebugUnitTest :quiz:assembleDebug :quiz:testDebugUnitTest`
Expected: BUILD SUCCESSFUL.

**Step 4: Commit**

```bash
git add core quiz
git commit -m "core: Login class, moved from the quiz app"
```

### Task 7: Move `WavRecorder` to `core/`

**Files:**
- Move: `app/src/main/java/app/thaivocab/recorder/audio/WavRecorder.kt` → `core/src/main/java/app/thaivocab/core/audio/WavRecorder.kt`
- Modify: every file in `app/` that imports `app.thaivocab.recorder.audio.WavRecorder`

**Step 1: Move the file and change the package**

```bash
mkdir -p core/src/main/java/app/thaivocab/core/audio
git mv app/src/main/java/app/thaivocab/recorder/audio/WavRecorder.kt core/src/main/java/app/thaivocab/core/audio/
```

Change the package line to `package app.thaivocab.core.audio`. Find the importers with `grep -rn "recorder.audio.WavRecorder" app/` and change each import.

**Step 2: Build all apps**

Run: `./gradlew --no-daemon :app:assembleDebug :boox:assembleDebug :quiz:assembleDebug`
Expected: BUILD SUCCESSFUL.

**Step 3: Commit**

```bash
git add -A app core
git commit -m "core: WavRecorder, moved from the recorder app"
```

---

## Phase 4: The practice app

### Task 8: Module scaffold

**Files:**
- Modify: `settings.gradle.kts` (add `":practice"` to `include`)
- Create: `practice/build.gradle.kts`, `practice/proguard-rules.pro`, `practice/personal.keystore`
- Create: `practice/src/main/AndroidManifest.xml`
- Create: `practice/src/main/res/` (copy from `quiz/src/main/res/`; change `app_name` to "Thai Practice")
- Create: `practice/src/main/java/app/thaivocab/practice/PracticeApp.kt`, `MainActivity.kt`

**Step 1: Copy the quiz module files**

```bash
mkdir -p practice/src/main/java/app/thaivocab/practice practice/src/test/java/app/thaivocab/practice
cp quiz/build.gradle.kts quiz/proguard-rules.pro quiz/personal.keystore practice/
cp -r quiz/src/main/res practice/src/main/
```

In `practice/build.gradle.kts`: set `namespace` and `applicationId` to `app.thaivocab.practice`, and remove the UnifiedPush dependency. Keep `testImplementation("junit:junit:4.13.2")`.

**Step 2: Manifest**

Copy `quiz/src/main/AndroidManifest.xml`. Changes: application name `.PracticeApp`; remove the `POST_NOTIFICATIONS` permission and the `QuizPushService` block; add `<uses-permission android:name="android.permission.RECORD_AUDIO" />`.

**Step 3: `PracticeApp.kt`**

```kotlin
package app.thaivocab.practice

import android.app.Application
import app.thaivocab.core.AppProfile

class PracticeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppProfile.source = "practice_app"
        AppProfile.releaseApk = "thai-vocab-practice.apk"
        AppProfile.releaseVersionFile = "version-practice.json"
    }
}
```

**Step 4: `MainActivity.kt`**

Copy from the quiz app. Remove the notification code and the UnifiedPush code. Request `RECORD_AUDIO` in `onCreate` when the permission is missing. For now the content is `Text("Thai Practice")`.

**Step 5: Build**

Run: `./gradlew --no-daemon :practice:assembleDebug`
Expected: BUILD SUCCESSFUL, file `practice/build/outputs/apk/debug/practice-debug.apk`.

**Step 6: Commit**

```bash
git add settings.gradle.kts practice
git commit -m "practice: empty app module"
```

### Task 9: Item selection (weakest first)

**Files:**
- Create: `practice/src/main/java/app/thaivocab/practice/Selection.kt`
- Test: `practice/src/test/java/app/thaivocab/practice/SelectionTest.kt`

**Step 1: Write the failing test**

```kotlin
package app.thaivocab.practice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SelectionTest {
    private fun stats(score: Double, mismatches: Int, attempts: Int) = ItemStats(score, mismatches, attempts)

    @Test fun `an item without attempts has the highest weakness`() {
        assertEquals(1.0, weakness(null), 1e-9)
    }

    @Test fun `score 5 without mismatches has weakness 0`() {
        assertEquals(0.0, weakness(stats(5.0, 0, 5)), 1e-9)
    }

    @Test fun `score 1 with only mismatches has weakness 1`() {
        assertEquals(1.0, weakness(stats(1.0, 5, 5)), 1e-9)
    }

    @Test fun `score counts 60 percent and mismatches 40 percent`() {
        // score 3 -> 0.5 * 0.6 = 0.30; 2 of 4 mismatches -> 0.5 * 0.4 = 0.20
        assertEquals(0.5, weakness(stats(3.0, 2, 4)), 1e-9)
    }

    @Test fun `weak items are picked more often than strong items`() {
        val all = mapOf("weak" to stats(1.0, 5, 5), "strong" to stats(5.0, 0, 5))
        val random = Random(1)
        val picks = List(1000) { pickNext(listOf("weak", "strong"), all, null, random) }
        assertTrue(picks.count { it == "weak" } > 900)
    }

    @Test fun `the previous item is not picked again when another item exists`() {
        val random = Random(1)
        repeat(50) { assertEquals("b", pickNext(listOf("a", "b"), emptyMap(), "a", random)) }
    }

    @Test fun `a single item is picked even when it was the previous item`() {
        assertEquals("a", pickNext(listOf("a"), emptyMap(), "a", Random(1)))
    }
}
```

**Step 2: Run the test to verify that it fails**

Run: `./gradlew --no-daemon :practice:testDebugUnitTest --tests "*SelectionTest"`
Expected: FAIL, unresolved reference `ItemStats`.

**Step 3: Write the implementation**

```kotlin
package app.thaivocab.practice

import kotlin.random.Random

/** The last five scored attempts of one item (view practice_stats, "recent" columns). */
data class ItemStats(val recentScore: Double, val recentMismatches: Int, val recentAttempts: Int)

/** 0 = strong, 1 = weak. An item without attempts counts as weak, so new items come up. */
fun weakness(s: ItemStats?): Double {
    if (s == null || s.recentAttempts == 0) return 1.0
    val scorePart = 1.0 - (s.recentScore - 1.0) / 4.0
    val mismatchPart = s.recentMismatches.toDouble() / s.recentAttempts
    return 0.6 * scorePart + 0.4 * mismatchPart
}

/** Picks an item id at random; the chance of an item rises with its weakness. */
fun pickNext(ids: List<String>, stats: Map<String, ItemStats>, previous: String?, random: Random = Random): String {
    val pool = ids.filter { it != previous }.ifEmpty { ids }
    val weights = pool.map { 0.05 + weakness(stats[it]) }
    var r = random.nextDouble() * weights.sum()
    for ((i, w) in weights.withIndex()) { r -= w; if (r <= 0) return pool[i] }
    return pool.last()
}
```

**Step 4: Run the test to verify that it passes**

Run: `./gradlew --no-daemon :practice:testDebugUnitTest --tests "*SelectionTest"`
Expected: 7 tests passed.

**Step 5: Commit**

```bash
git add practice/src
git commit -m "practice: weakest-first item selection"
```

### Task 10: PCM functions for the playback modes

All playback modes are built from two mono 16 kHz PCM arrays. The pure functions are tested without a phone.

**Files:**
- Create: `practice/src/main/java/app/thaivocab/practice/audio/Pcm.kt`
- Test: `practice/src/test/java/app/thaivocab/practice/audio/PcmTest.kt`

**Step 1: Write the failing test**

```kotlin
package app.thaivocab.practice.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmTest {
    private val rate = 16_000

    @Test fun `trimStart removes the silence before the first loud sample, minus 20 ms`() {
        val clip = FloatArray(rate) { if (it >= 8000) 0.5f else 0f }   // loud from 0.5 s
        assertEquals(rate - 8000 + 320, trimStart(clip, rate).size)
    }

    @Test fun `trimStart keeps a clip that is silent everywhere`() {
        assertEquals(100, trimStart(FloatArray(100), rate).size)
    }

    @Test fun `mix adds two clips at half volume and keeps the longer length`() {
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 0.25f), mix(floatArrayOf(0.5f, 0.5f, 0.5f), floatArrayOf(0.5f, 0.5f)), 1e-6f)
    }

    @Test fun `slice cuts by seconds and stays inside the clip`() {
        val clip = FloatArray(rate * 2) { it.toFloat() }
        assertEquals(rate / 2, slice(clip, rate, 0.5, 1.0).size)
        assertEquals(8000f, slice(clip, rate, 0.5, 1.0)[0])
        assertEquals(rate, slice(clip, rate, 1.0, 9.0).size)
    }

    @Test fun `resample halves the length from 32 kHz to 16 kHz`() {
        assertEquals(1600, resample(FloatArray(3200), 32_000, rate).size)
    }

    @Test fun `concat joins clips with a gap of silence`() {
        assertEquals(100 + 4800 + 50, concat(listOf(FloatArray(100), FloatArray(50)), rate, gapSeconds = 0.3).size)
    }

    @Test fun `wordPairs gives the model slice and the user slice for each word`() {
        val model = FloatArray(rate); val user = FloatArray(rate * 2)
        val pairs = wordPairs(model, listOf(0.0 to 0.5, 0.5 to 1.0), user, listOf(0.0 to 1.0, 1.0 to 2.0), rate)
        assertEquals(2, pairs.size)
        assertEquals(rate / 2, pairs[0].model.size)
        assertEquals(rate, pairs[0].user.size)
        assertEquals(0.75, pairs[0].targetSeconds, 1e-9)   // mean of 0.5 s and 1.0 s
    }
}
```

**Step 2: Run the test to verify that it fails**

Run: `./gradlew --no-daemon :practice:testDebugUnitTest --tests "*PcmTest"`
Expected: FAIL, unresolved references.

**Step 3: Write the implementation**

```kotlin
package app.thaivocab.practice.audio

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Removes leading silence. Keeps 20 ms before the first sample above [threshold]. */
fun trimStart(clip: FloatArray, rate: Int, threshold: Float = 0.02f): FloatArray {
    val first = clip.indexOfFirst { abs(it) > threshold }
    if (first < 0) return clip
    return clip.copyOfRange(max(0, first - rate / 50), clip.size)
}

/** Both clips at the same moment, each at half volume. */
fun mix(a: FloatArray, b: FloatArray): FloatArray =
    FloatArray(max(a.size, b.size)) { i -> (a.getOrElse(i) { 0f } + b.getOrElse(i) { 0f }) / 2f }

fun slice(clip: FloatArray, rate: Int, start: Double, end: Double): FloatArray {
    val from = min(clip.size, max(0, (start * rate).toInt()))
    val to = min(clip.size, max(from, (end * rate).toInt()))
    return clip.copyOfRange(from, to)
}

/** Linear resampling; enough for speech playback. */
fun resample(clip: FloatArray, from: Int, to: Int): FloatArray {
    if (from == to || clip.isEmpty()) return clip
    val n = (clip.size.toLong() * to / from).toInt()
    return FloatArray(n) { i ->
        val pos = i.toDouble() * from / to
        val k = pos.toInt()
        val f = (pos - k).toFloat()
        clip[k] * (1 - f) + clip[min(k + 1, clip.size - 1)] * f
    }
}

fun concat(parts: List<FloatArray>, rate: Int, gapSeconds: Double): FloatArray {
    val gap = FloatArray((gapSeconds * rate).toInt())
    return parts.flatMapIndexed { i, p -> if (i == 0) listOf(p) else listOf(gap, p) }
        .fold(FloatArray(0)) { acc, p -> acc + p }
}

/** One word of the "Word by word" mode. Both slices are played at [targetSeconds]. */
class WordPair(val model: FloatArray, val user: FloatArray, val targetSeconds: Double)

fun wordPairs(
    model: FloatArray, modelTimes: List<Pair<Double, Double>>,
    user: FloatArray, userTimes: List<Pair<Double, Double>>, rate: Int,
): List<WordPair> = modelTimes.zip(userTimes).map { (m, u) ->
    val ms = slice(model, rate, m.first, m.second)
    val us = slice(user, rate, u.first, u.second)
    WordPair(ms, us, (ms.size + us.size) / 2.0 / rate)
}
```

**Step 4: Run the test to verify that it passes**

Run: `./gradlew --no-daemon :practice:testDebugUnitTest --tests "*PcmTest"`
Expected: 7 tests passed.

**Step 5: Commit**

```bash
git add practice/src
git commit -m "practice: PCM functions for the playback modes"
```

### Task 11: Decoder and player

**Files:**
- Create: `practice/src/main/java/app/thaivocab/practice/audio/Decoder.kt`
- Create: `practice/src/main/java/app/thaivocab/practice/audio/Player.kt`

**Step 1: `Decoder.kt`**

`fun decode(file: File): FloatArray` returns mono 16 kHz samples in the range -1..1.

- A WAV file (header `RIFF`): read the sample rate, channel count and 16-bit PCM data from the header directly.
- Any other file (a native clip can be MP3 or M4A): `MediaExtractor` + `MediaCodec` to 16-bit PCM.
- Then average the channels to mono and call `resample(..., 16_000)`.

**Step 2: `Player.kt`**

```kotlin
/** Plays PCM clips (mono, 16 kHz). One sound at a time: a new call stops the previous one. */
class Player {
    fun play(clip: FloatArray, speed: Float = 1f, onDone: () -> Unit = {})
    fun playSequence(parts: List<Pair<FloatArray, Float>>, gapMs: Long = 250, onDone: () -> Unit = {})
    fun stop()
}
```

Implementation: an `AudioTrack` in `MODE_STATIC` with `ENCODING_PCM_FLOAT`, `setPlaybackParams(PlaybackParams().setSpeed(speed).setPitch(1f))`, and `setNotificationMarkerPosition(clip.size)` with a listener for `onDone`. Android changes the speed without a change of pitch.

The five buttons call the player like this (`thai` and `me` are the decoded clips, after `trimStart`):

| Button | Call |
|---|---|
| Thai | `play(thai)` |
| Me | `play(me)` |
| Thai, then me | `play(concat(listOf(thai, me), 16_000, 0.3))` |
| Word by word | `playSequence(wordPairs(...).flatMap { listOf(it.model to speedFor(it.model, it), it.user to speedFor(it.user, it)) })`, where `speedFor(slice, pair) = (slice.size / 16_000.0 / pair.targetSeconds).toFloat().coerceIn(0.5f, 2f)` |
| Overlay | `play(mix(thai, me))` |

The "Word by word" button is enabled only when the item has more than one word and both `native_word_times` and the attempt's `word_times` exist. The attempt's `word_times` arrive from the server a few seconds after the recording.

**Step 3: Build**

Run: `./gradlew --no-daemon :practice:assembleDebug`
Expected: BUILD SUCCESSFUL.

**Step 4: Commit**

```bash
git add practice/src
git commit -m "practice: audio decoder and player"
```

### Task 12: Server client

**Files:**
- Create: `practice/src/main/java/app/thaivocab/practice/PracticeApi.kt`
- Read first: `quiz/src/main/java/app/thaivocab/quiz/QuizApi.kt` (label handling, error classes) and `core/.../sync/Supabase.kt`.

**Step 1: Write the class**

All calls run on `Dispatchers.IO` and take the token from `Login` (Task 6).

```kotlin
data class Item(
    val id: String, val thai: String, val romanization: String, val english: String,
    val words: List<String>, val modelPath: String?, val modelWordTimes: List<Pair<Double, Double>>?,
)
data class Attempt(
    val id: String, val itemId: String, val createdAt: String, val score: Int?, val audioPath: String?,
    val elevenlabs: Heard, val paxa: Heard, val explanation: String?, val wordTimes: List<Pair<Double, Double>>?,
)
/** What one service returned: the text and the match mark, or the error text. */
data class Heard(val text: String?, val match: Boolean?, val error: String?)

class PracticeApi private constructor(context: Context) {
    suspend fun labels(): List<LabelOption>                       // as in QuizApi.labels()
    suspend fun itemIds(labels: List<String>): List<String>       // vocab_active, thai not null; label = context or teacher
    suspend fun stats(): Map<String, ItemStats>                   // view practice_stats
    suspend fun statRows(): List<StatRow>                         // practice_stats joined with thai/english, for the statistics screen
    suspend fun prepare(itemId: String): Item                     // POST functions/v1/practice {"action":"prepare"}
    suspend fun modelClip(item: Item): File                       // download to cacheDir/model/<id>, reuse an existing file
    suspend fun saveAttempt(itemId: String, wav: File): String    // new uuid; upload "<user id>/practice/<id>.wav"; upsert row; returns id
    suspend fun process(attemptId: String): Attempt               // POST {"action":"attempt"}
    suspend fun setScore(attemptId: String, score: Int)           // upsert {id, self_score}
    suspend fun attempts(itemId: String): List<Attempt>           // newest first
    suspend fun attemptClip(a: Attempt): File                     // download to cacheDir/attempts/<id>.wav
    suspend fun deleteAttempt(a: Attempt)                         // delete the row; the clip is removed by the function "cleanup" path or directly
    suspend fun cleanupOncePerDay()                               // POST {"action":"cleanup"}; remembers the date in SharedPreferences
}
```

Notes for the implementation:

- `SupabaseApi.upsert` sends `Prefer: resolution=merge-duplicates`, so a row with only `id` and `self_score` updates the score and keeps the other columns. The first upsert of an attempt must contain `id`, `item_id` and `audio_path`.
- `SupabaseApi` has no call for a function other than `process`, and no call to delete a Storage object. Add to `core/.../Supabase.kt`: `fun function(token, name, body: JSONObject): JSONObject` (with a read timeout of 150 s) and `fun deleteFile(token, bucket, path)` (`DELETE /storage/v1/object/<bucket>/<path>`). `deleteAttempt` calls `deleteFile` and then `delete`.
- The label filter uses the same PostgREST `or=(context.eq."x",teacher.eq."x")` form as `chooseWord` in `supabase/functions/daily-quiz/index.ts`.

**Step 2: Build all apps (the change touches `core/`)**

Run: `./gradlew --no-daemon :core:testDebugUnitTest :app:assembleDebug :boox:assembleDebug :quiz:assembleDebug :practice:assembleDebug`
Expected: BUILD SUCCESSFUL.

**Step 3: Commit**

```bash
git add core practice
git commit -m "practice: server client"
```

### Task 13: Screens

**Files:**
- Create: `practice/src/main/java/app/thaivocab/practice/ui/PracticeActions.kt`
- Create: `practice/src/main/java/app/thaivocab/practice/ui/PracticeViewModel.kt`
- Create: `practice/src/main/java/app/thaivocab/practice/ui/PracticeScreen.kt`
- Create: `practice/src/main/java/app/thaivocab/practice/ui/StatsScreen.kt`
- Modify: `practice/src/main/java/app/thaivocab/practice/MainActivity.kt`
- Test: `practice/src/test/java/app/thaivocab/practice/ScreenshotTest.kt`
- Read first: `quiz/.../ui/QuizActions.kt`, `QuizViewModel.kt`, `QuizScreen.kt`, and `quiz/src/test/.../ScreenshotTest.kt`. Follow the same split: an interface `PracticeActions` with `StateFlow`s, a view model that implements the interface, and composables that take only the interface, so Paparazzi can draw each state with sample data.

**Step 1: State**

```kotlin
sealed interface Screen {
    data object Login : Screen
    data object Loading : Screen
    data class Empty(val message: String) : Screen                  // no items for the label filter
    data class Round(
        val item: Item,
        val phase: Phase,
        val recording: Boolean = false,
        val playing: Mode? = null,
        val canWordByWord: Boolean = false,
        val result: Attempt? = null,          // set when the server answered
        val serverError: String? = null,
    ) : Screen
    data object Stats : Screen
}
enum class Phase { Listen, Compare, Scored }
enum class Mode { Thai, Me, ThaiThenMe, WordByWord, Overlay }
```

- `Listen`: the item is shown; buttons **Thai** and the record button.
- `Compare`: the user released the record button. The view model saves the WAV, uploads it and calls `process` in the background. The screen shows the five playback buttons, the record button (a new recording replaces the attempt: delete the old attempt, then save the new one) and the five score buttons.
- `Scored`: the user tapped a score. The view model calls `setScore`. The screen shows the two transcriptions with a match or mismatch mark each (or the error text of a failed service), the explanation, and the buttons **Again** and **Next**. While the server has not answered, the screen shows "Waiting for the transcriptions…".

The transcriptions must stay hidden in the phase `Compare`, even when the server has already answered.

**Step 2: Practice screen layout (portrait, one hand)**

Top bar: label filter (as in the quiz app), a button to the statistics screen, the update banner of `core` (`Updater`). Centre: Thai text (large), romanization, English; for a phrase, the words of `item.words` as chips. Lower part: the playback buttons in one row group, then the score row: five buttons of equal width, at least 64 dp high, labelled 1 to 5, across the full width. Bottom: the record button, "Hold" under it, as in the recorder app.

**Step 3: Statistics screen**

Top: two lines, "ElevenLabs agrees with your score: N %" and "Paxa agrees with your score: N %". A service agrees with an attempt when (match and score ≥ 4) or (mismatch and score ≤ 2); attempts with score 3 and attempts where the service failed are left out. Below: a list of items with attempts, average score and the match rate for each service, weakest first. A tap on an item opens its attempts; a tap on an attempt plays the clip (while the clip exists); each attempt has a delete action with a confirmation.

**Step 4: Screenshot test**

Draw these states with sample data: `Round` in each phase (`Scored` once with two matches, once with one mismatch and an explanation, once with one failed service), `Empty`, and the statistics screen.

Run: `./gradlew --no-daemon :practice:recordPaparazziDebug`
Expected: PNG files in `practice/src/test/snapshots/images/`. Look at each PNG with the Read tool and correct layout faults (clipped text, buttons off the screen).

**Step 5: Wire up `MainActivity` and call `cleanupOncePerDay()` after a successful login check**

**Step 6: Build and run the unit tests**

Run: `./gradlew --no-daemon :practice:testDebugUnitTest :practice:assembleDebug`
Expected: BUILD SUCCESSFUL.

**Step 7: Commit**

```bash
git add practice
git commit -m "practice: practice screen and statistics screen"
```

---

## Phase 5: Build, documents, release

### Task 14: GitHub build and documents

**Files:**
- Modify: `.github/workflows/build.yml`
- Modify: `README.md`, `CLAUDE.md`

**Step 1: Build workflow**

Add `practice` to the outputs of the job `changes`, add a filter `practice` (`*shared` and `'practice/**'`), and add a job `practice` that copies the job `quiz` with these changes: `./gradlew --no-daemon :practice:testDebugUnitTest :practice:assembleRelease`, APK name `thai-vocab-practice.apk`, artifact names `thai-vocab-practice-apk` and `screenshots-practice`, version file `version-practice.json`.

**Step 2: Documents**

`README.md`: add the practice app to the table "Parts of the project" and add a short section "Practice app" (what one round looks like, the secret `PAXA_API_KEY`). `CLAUDE.md`: change "Two Android apps" to name all four apps.

**Step 3: Commit**

```bash
git add .github README.md CLAUDE.md
git commit -m "practice: GitHub build and documents"
```

### Task 15: Release and test on the Pixel

Each step here changes a live system. Ask the user before each step.

1. Push the branch `practice-app` and merge it into `claude/elegant-gates-odn9kz`. The Supabase GitHub integration applies the migration of Task 2.
2. Deploy the function and set the secret (Task 5, Step 5), if not done yet.
3. Install the APK from the GitHub build on the Pixel.
4. Manual test, with one single word and one phrase of four or more words:
   - **Thai** plays the model; an item without a native clip gets a Paxa clip on first use.
   - Record; each of the five playback buttons plays the right sound.
   - The transcriptions stay hidden until the score.
   - After the score: both transcriptions, marks, and an explanation for a mismatch (say a word wrongly on purpose).
   - **Again** and **Next** work; the statistics screen shows the attempts; an attempt can be deleted.
5. Use superpowers:verification-before-completion before the work is reported as finished.
