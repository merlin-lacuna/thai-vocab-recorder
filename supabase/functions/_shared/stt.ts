// Speech-to-text clients for the "practice" function and for scripts/stt_spike.ts.
// Only web APIs (fetch, FormData, Blob), so the file runs on Deno and on Node.

export interface TimedPiece { text: string; start: number; end: number }
export interface SttResult { text: string; pieces: TimedPiece[]; raw: unknown }

/** ElevenLabs Scribe. `pieces` holds one entry for each character (spaces removed). */
export async function elevenlabsStt(
  audio: Blob, apiKey: string, fileName = "clip.wav", model = "scribe_v1",
): Promise<SttResult> {
  const form = new FormData();
  form.append("model_id", model);
  form.append("language_code", "tha");
  form.append("tag_audio_events", "false");
  form.append("timestamps_granularity", "character");
  form.append("file", audio, fileName);
  const res = await fetch("https://api.elevenlabs.io/v1/speech-to-text", {
    method: "POST", headers: { "xi-api-key": apiKey }, body: form, signal: AbortSignal.timeout(30_000),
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
  return { text: (json.text ?? "").trim(), pieces, raw: json };
}

/**
 * Paxa speech-to-text. `pieces` holds one entry for each word that Paxa returns.
 * Paxa answers 429 when the plan's request limit for one minute is used up; the call
 * then waits and tries again, at most [tries] times in total. The worst case (3 x 25 s
 * plus 20 s of waiting) stays inside the 150 s limit of a Supabase Edge Function.
 */
export async function paxaStt(
  audio: Blob, apiKey: string, fileName = "clip.wav", model = "paxa-stt-lite-v1-preview", tries = 3,
): Promise<SttResult> {
  for (let attempt = 1; ; attempt++) {
    const form = new FormData();
    form.append("audio", audio, fileName);
    form.append("model", model);
    form.append("timestamps", "word");
    form.append("language", "th");
    const res = await fetch("https://api.paxalabs.com/v1/stt", {
      method: "POST", headers: { Authorization: `Bearer ${apiKey}` }, body: form, signal: AbortSignal.timeout(25_000),
    });
    const body = await res.text();
    if (res.status === 429 && attempt < tries) {
      const seconds = Number(res.headers.get("retry-after")) || 5 * attempt;
      await new Promise((done) => setTimeout(done, Math.min(seconds, 10) * 1000));
      continue;
    }
    if (!res.ok) throw new Error(`Paxa ${res.status}: ${body.slice(0, 300)}`);
    const json = JSON.parse(body);
    if (json.title && json.text === undefined) throw new Error(`Paxa: ${json.title}`);
    // deno-lint-ignore no-explicit-any
    const pieces = (json.words ?? []).map((w: any) => ({ text: w.text ?? "", start: w.start, end: w.end }));
    return { text: (json.text ?? "").trim(), pieces, raw: json };
  }
}
