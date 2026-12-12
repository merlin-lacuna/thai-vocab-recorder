import assert from "node:assert/strict";
import { test } from "node:test";
import { wordsFromPieces, wordTimes } from "./wordtimes.ts";

// One piece for each character, 0.1 s each.
const chars = (text: string) => [...text].map((c, i) => ({ text: c, start: i / 10, end: (i + 1) / 10 }));

test("exact characters: each word gets the times of its own characters", () => {
  assert.deepEqual(wordTimes(["ไป", "กิน"], chars("ไปกิน")), [[0, 0.2], [0.2, 0.5]]);
});

test("different transcription: the words share the time by their length", () => {
  // target 2 + 3 characters, heard 10 characters -> cut after 40 %
  assert.deepEqual(wordTimes(["ไป", "กิน"], chars("กขคงจฉชซฌญ")), [[0, 0.4], [0.4, 1]]);
});

test("word pieces with the same split give the times of the pieces", () => {
  const pieces = [{ text: "คุณ", start: 0.08, end: 0.32 }, { text: "ว่า", start: 0.32, end: 0.6 }];
  assert.deepEqual(wordTimes(["คุณ", "ว่า"], pieces), [[0.08, 0.32], [0.32, 0.6]]);
});

test("punctuation in a piece does not count as a character", () => {
  const pieces = [{ text: "ไหม", start: 0, end: 0.3 }, { text: "คะ?", start: 0.3, end: 0.5 }];
  assert.deepEqual(wordTimes(["ไหม", "คะ"], pieces), [[0, 0.3], [0.3, 0.5]]);
});

test("a single word covers the whole speech", () => {
  assert.deepEqual(wordTimes(["ไก่"], chars("ไข่")), [[0, 0.3]]);
});

test("no pieces gives null", () => {
  assert.equal(wordTimes(["ไก่"], []), null);
});

test("wordsFromPieces returns the words of a matching transcription", () => {
  const pieces = [{ text: "สบายดี", start: 0, end: 1 }, { text: "ไหม", start: 1, end: 2 }, { text: "คะ?", start: 2, end: 3 }];
  assert.deepEqual(wordsFromPieces("สบายดีไหมคะ", pieces), ["สบายดี", "ไหม", "คะ"]);
});

test("a particle that the speaker added does not shift the cuts", () => {
  assert.deepEqual(wordTimes(["ไป", "กิน", "ข้าว"], chars("ไปกินข้าวครับ")), [[0, 0.2], [0.2, 0.5], [0.5, 0.9]]);
});

test("pieces without times are left out", () => {
  // deno-lint-ignore no-explicit-any
  const pieces = [{ text: "ไก่", start: undefined as any, end: undefined as any }];
  assert.equal(wordTimes(["ไก่"], pieces), null);
});

test("wordsFromPieces accepts the written-out word for a repetition mark", () => {
  const pieces = [{ text: "แปลก", start: 0, end: 1 }, { text: "แปลก", start: 1, end: 2 }];
  assert.deepEqual(wordsFromPieces("แปลกๆ", pieces), ["แปลก", "แปลก"]);
});

test("wordsFromPieces returns null for a different transcription", () => {
  assert.equal(wordsFromPieces("ไก่", [{ text: "ไข่", start: 0, end: 1 }]), null);
});

test("wordsFromPieces returns null when only an added particle makes the text match", () => {
  const pieces = [{ text: "ขอบคุณ", start: 0, end: 1 }, { text: "ครับ", start: 1, end: 2 }];
  assert.equal(wordsFromPieces("ขอบคุณ", pieces), null);
});
