// Phrases on a photographed sign: the JSON schema for Claude's answer, and the check
// of that answer before the Edge Function "read-sign" returns it to the phone.
// Box values are fractions (0 to 1) of the image width and height.

export interface Box {
  x: number; // left edge
  y: number; // top edge
  w: number; // width
  h: number; // height
}

export interface Phrase {
  thai: string;
  english: string;
  box: Box;
}

const BOX_SCHEMA = {
  type: "object",
  properties: {
    x: { type: "number" },
    y: { type: "number" },
    w: { type: "number" },
    h: { type: "number" },
  },
  required: ["x", "y", "w", "h"],
  additionalProperties: false,
};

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
          box: BOX_SCHEMA,
        },
        required: ["thai", "english", "box"],
        additionalProperties: false,
      },
    },
  },
  required: ["phrases"],
  additionalProperties: false,
};

const THAI_SCRIPT = /[฀-๿]/;

// Limits a value to 0..1 and rounds it to 4 decimals. NaN stays NaN.
function fraction(v: number): number {
  const clamped = Math.min(1, Math.max(0, v));
  return Math.round(clamped * 1e4) / 1e4;
}

// Returns the valid phrases of Claude's answer: only text with Thai script, each Thai
// text once, and a box that is inside the image. Entries with a box value that is not
// a number are removed. Returns an empty list if the answer is not a list.
export function cleanPhrases(raw: unknown): Phrase[] {
  if (!Array.isArray(raw)) return [];
  const out: Phrase[] = [];
  const seen = new Set<string>();
  for (const item of raw) {
    if (item === null || typeof item !== "object") continue;
    const entry = item as Record<string, unknown>;
    if (typeof entry.thai !== "string") continue;
    const thai = entry.thai.trim();
    if (!THAI_SCRIPT.test(thai) || seen.has(thai)) continue;
    const box = entry.box as Record<string, unknown> | null | undefined;
    if (box === null || typeof box !== "object") continue;
    const x = fraction(Number(box.x));
    const y = fraction(Number(box.y));
    let w = fraction(Number(box.w));
    let h = fraction(Number(box.h));
    if (![x, y, w, h].every(Number.isFinite)) continue;
    w = fraction(Math.min(w, 1 - x));
    h = fraction(Math.min(h, 1 - y));
    const english = typeof entry.english === "string" ? entry.english.trim() : "";
    seen.add(thai);
    out.push({ thai, english, box: { x, y, w, h } });
  }
  return out;
}
