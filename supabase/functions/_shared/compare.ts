// Comparison of a transcription with the Thai text of an item.

/**
 * Polite particles at the end of a text. The comparison ignores them on both sides: the
 * learner is male (ครับ), many model recordings have a female speaker (คะ, ค่ะ), and a
 * particle that is added or left out is not a pronunciation error.
 */
const PARTICLES = ["ครับ", "คับ", "ค่ะ", "คะ", "ค้าบ"];
const REPEAT = "ๆ";

/** Removes spaces, punctuation and Latin letters; keeps Thai letters, marks and digits. */
export function normalize(text: string): string {
  return text.normalize("NFC").replace(/[^\u0E00-\u0E7F0-9]/g, "").replace(/[\u0E2F\u0E4F\u0E5A\u0E5B]/g, "");
}

/**
 * All texts that [s] can stand for when each repetition mark (ๆ) is written out.
 * The mark repeats the word before it; the length of that word is unknown here, so every
 * possible length gives one candidate.
 */
function writtenOut(s: string): string[] {
  const i = s.indexOf(REPEAT);
  if (i < 0) return [s];
  const head = s.slice(0, i);
  const rest = s.slice(i + 1);
  const out: string[] = [];
  // A Thai word has at least two characters in almost every case; a length of one would
  // make "มากๆ" equal to "มากก".
  for (let k = 2; k <= head.length; k++) out.push(...writtenOut(head + head.slice(-k) + rest));
  return out;
}

/** Equal normalized texts; "แปลกๆ" and "แปลกแปลก" count as equal. */
function equal(a: string, b: string): boolean {
  if (a === b) return true;
  if (!a.includes(REPEAT) && !b.includes(REPEAT)) return false;
  const candidates = new Set(writtenOut(a));
  return writtenOut(b).some((x) => candidates.has(x));
}

function withoutParticle(text: string): string {
  for (const p of PARTICLES) if (text.endsWith(p) && text.length > p.length) return text.slice(0, -p.length);
  return text;
}

/** True when both texts are equal after normalization, particles included. */
export function equalText(a: string, b: string): boolean {
  const x = normalize(a);
  const y = normalize(b);
  return !!x && !!y && equal(x, y);
}

/** True when [heard] is the target text. A polite particle at the end of either text is ignored. */
export function sameText(target: string, heard: string): boolean {
  const t = normalize(target);
  const h = normalize(heard);
  if (!t || !h) return false;
  return equal(t, h) || equal(withoutParticle(t), withoutParticle(h));
}

/**
 * Number of characters at the end of [heard] that are a polite particle which the speaker
 * added to the target text; 0 when the speaker added none.
 */
export function addedParticleLength(target: string, heard: string): number {
  const t = normalize(target);
  const h = normalize(heard);
  const short = withoutParticle(h);
  return short !== h && !equal(t, h) && equal(t, short) ? [...h].length - [...short].length : 0;
}
