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
