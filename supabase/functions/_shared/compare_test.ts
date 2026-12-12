// Run (Node 24 or later): node --test supabase/functions/_shared/
import assert from "node:assert/strict";
import { test } from "node:test";
import { addedParticleLength, equalText, normalize, sameText } from "./compare.ts";

test("normalize removes spaces and punctuation", () => {
  assert.equal(normalize(" ไป กิน ข้าว! "), "ไปกินข้าว");
  assert.equal(normalize("สบายดีไหมคะ?"), "สบายดีไหมคะ");
});

test("same text matches in spite of spaces", () => {
  assert.equal(sameText("ไปกินข้าว", "ไป กิน ข้าว"), true);
});

test("a polite particle that the speaker adds is ignored", () => {
  assert.equal(sameText("ขอบคุณ", "ขอบคุณครับ"), true);
});

test("a polite particle of the target that the speaker leaves out is ignored", () => {
  assert.equal(sameText("ขอบคุณครับ", "ขอบคุณ"), true);
});

test("a female particle in the target and a male particle in the speech match", () => {
  assert.equal(sameText("สบายดีไหมคะ", "สบายดีไหมครับ"), true);
});

test("a text that is only a particle is compared as it is", () => {
  assert.equal(sameText("ครับ", "ครับ"), true);
  assert.equal(sameText("ครับ", "คะ"), false);
});

test("equalText does not ignore particles", () => {
  assert.equal(equalText("ขอบคุณ", "ขอบคุณครับ"), false);
  assert.equal(equalText("แปลกแปลก", "แปลกๆ"), true);
});

test("addedParticleLength counts the characters of an added particle", () => {
  assert.equal(addedParticleLength("ไปกินข้าว", "ไปกินข้าวครับ"), 4);
  assert.equal(addedParticleLength("ขอบคุณครับ", "ขอบคุณครับ"), 0);
  assert.equal(addedParticleLength("ไก่", "ไข่"), 0);
});

test("a one-letter repetition does not count as the repetition mark", () => {
  assert.equal(sameText("มากๆ", "มากก"), false);
});

test("a different word is a mismatch", () => {
  assert.equal(sameText("ไก่", "ไข่"), false);
});

test("an empty transcription is a mismatch", () => {
  assert.equal(sameText("ไก่", ""), false);
});

test("the repetition mark equals the repeated word, in both directions", () => {
  assert.equal(sameText("ได้เห็นสัตว์แปลกแปลก", "ได้เห็นสัตว์แปลกๆ"), true);
  assert.equal(sameText("ได้เห็นสัตว์แปลกๆ", "ได้เห็นสัตว์แปลกแปลก"), true);
  assert.equal(sameText("แปลกๆ", "แปลกๆ"), true);
});

test("the repetition mark does not hide a different word", () => {
  assert.equal(sameText("ได้เห็นสัตว์แปลกแปลก", "ได้เห็นสัตว์แปลๆ"), false);
});

test("a phrase that is said twice is a mismatch", () => {
  assert.equal(sameText("สบายดีไหมคะ", "สบายดีไหมคะ สบายดีไหมคะ"), false);
});
