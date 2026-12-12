// Word split and word timings from the timed pieces of a transcription.
import { addedParticleLength, equalText, normalize } from "./compare.ts";
import type { TimedPiece } from "./stt.ts";

/**
 * The words of the target text, taken from a transcription that returns whole words
 * (Paxa). Returns null when the words do not join to the target text. A repetition mark
 * (ๆ) on one side and the written-out word on the other side count as the same text.
 */
export function wordsFromPieces(target: string, pieces: TimedPiece[]): string[] | null {
  const words = pieces.map((p) => normalize(p.text)).filter(Boolean);
  return words.length && equalText(target, words.join("")) ? words : null;
}

/**
 * Start and end time of each target word in a recording.
 *
 * [pieces] are the timed characters (ElevenLabs) or the timed words (Paxa) of a
 * transcription. Each piece is divided evenly over its characters. The target words then
 * take the characters in order, by their length in the target text. The result is exact
 * when the pieces are the target words, and proportional for a different transcription.
 * A polite particle that the speaker added after the target text is left out, so the
 * particle does not shift the cuts.
 * Returns null when the transcription has no timed text.
 */
export function wordTimes(words: string[], pieces: TimedPiece[]): [number, number][] | null {
  const timed = pieces.filter((p) => Number.isFinite(p.start) && Number.isFinite(p.end));
  const heard = timed.map((p) => p.text).join("");
  const all = timed.flatMap((p) => {
    const n = [...normalize(p.text)].length;
    return Array.from({ length: n }, (_, i) => ({
      start: p.start + ((p.end - p.start) * i) / n,
      end: p.start + ((p.end - p.start) * (i + 1)) / n,
    }));
  });
  const added = addedParticleLength(words.join(""), heard);
  const chars = added ? all.slice(0, all.length - added) : all;
  const lengths = words.map((w) => [...normalize(w)].length);
  const total = lengths.reduce((a, b) => a + b, 0);
  if (!chars.length || !total) return null;
  const round = (x: number) => Math.round(x * 1000) / 1000;
  const result: [number, number][] = [];
  let done = 0;
  for (const len of lengths) {
    const from = Math.min(chars.length - 1, Math.round((done / total) * chars.length));
    done += len;
    const to = Math.min(chars.length, Math.max(from + 1, Math.round((done / total) * chars.length)));
    result.push([round(chars[from].start), round(chars[to - 1].end)]);
  }
  return result;
}
