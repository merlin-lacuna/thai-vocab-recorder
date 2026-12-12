// Word split and word timings from the timed pieces of a transcription.
import { normalize, sameText } from "./compare.ts";
import type { TimedPiece } from "./stt.ts";

/**
 * The words of the target text, taken from a transcription that returns whole words
 * (Paxa). Returns null when the transcription is not the target text, or when its words
 * do not join to the target text exactly.
 */
export function wordsFromPieces(target: string, pieces: TimedPiece[]): string[] | null {
  const words = pieces.map((p) => normalize(p.text)).filter(Boolean);
  if (!words.length || !sameText(target, words.join(""))) return null;
  return words.join("") === normalize(target) ? words : null;
}

/**
 * Start and end time of each target word in a recording.
 *
 * [pieces] are the timed characters (ElevenLabs) or the timed words (Paxa) of a
 * transcription. Each piece is divided evenly over its characters. The target words then
 * take the characters in order, by their length in the target text. The result is exact
 * when the pieces are the target words, and proportional for a different transcription.
 * Returns null when the transcription has no timed text.
 */
export function wordTimes(words: string[], pieces: TimedPiece[]): [number, number][] | null {
  const chars = pieces.flatMap((p) => {
    const n = [...normalize(p.text)].length;
    return Array.from({ length: n }, (_, i) => ({
      start: p.start + ((p.end - p.start) * i) / n,
      end: p.start + ((p.end - p.start) * (i + 1)) / n,
    }));
  });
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
