# Practice app – findings of the speech-to-text test

Date: 2026-12-12. Script: `scripts/stt_spike.ts` (run with Node 24: `node scripts/stt_spike.ts <clips>`).
Clips: 6 native clips from the CreamyCoconut samples of the old pronunciation app, and 6
recordings of the user from `app/backend/data/attempts` of that app.

## Results

| Clip | Target | ElevenLabs (`scribe_v1`) | Paxa (`paxa-stt-lite-v1-preview`) |
|---|---|---|---|
| native CC01 | สบายดีไหมคะ | same | same, plus "?" |
| native CC20 | เอื้อมไม่ถึง | same | same |
| native CC06 | คุณว่าฉันควรจะไปเหรอ | same | same |
| native CC30 | ขอถามความคิดเห็นหน่อยได้ไหม | same | same |
| native CC09 | ได้เห็นสัตว์แปลกแปลก | ได้เห็นสัตว์แปลกๆ | same |
| native CC18 | อยู่ในห้องเก็บขยะ | same | same |
| user CC01 (phrase said twice) | สบายดีไหมคะ | สบายดีไหมคะ สบายดีไหมคะ | สบายดีไหมคะสบายดี |
| user CC20 (this file is a copy of the native clip) | เอื้อมไม่ถึง | same | same |
| user CC06 | คุณว่าฉันควรจะไปเหรอ | same | same |
| user CC30 (unclear speech) | ขอถามความคิดเห็นหน่อยได้ไหม | ค คา ฑ ม มะม่วง | คคทมมม |
| user CC09 | ได้เห็นสัตว์แปลกแปลก | ได้เห็นสัตว์แปลกๆ | request refused: rate limit (429) |
| user CC18 | อยู่ในห้องเก็บขยะ | same | request refused: rate limit (429) |

## Timings

- **ElevenLabs** returns one start and end time for each Thai character. The times rise
  steadily over each phrase, with one fault: when the audio ends in the middle of a word,
  the last characters all get the end time of the clip.
- **Paxa** returns whole Thai words with a start and end time for each word, for example
  `คุณ[0.08-0.32] ว่า[0.32-0.60] ฉัน[0.60-0.88] ควรจะ[0.88-1.36] ไป[1.36-1.64] เหรอ[1.64-1.96]`.
  Paxa groups some compounds as one word (`ควรจะ`, `ความคิดเห็น`).

## Consequences for the plan

1. **Word split and word timings can come from Paxa.** When the Paxa text is the target
   text, the Paxa words give the word split and the word timings directly. The mapping of
   ElevenLabs character times (Task 4) is then the fallback for a recording that Paxa
   transcribes differently. A Claude call for the word split is not needed in the normal case.
2. **The comparison must treat `ๆ` as a repetition.** `แปลกๆ` and `แปลกแปลก` are the same
   text. Paxa adds punctuation ("?"), which the normalization already removes.
3. **Paxa limits the request rate.** The 11th and 12th request within about 40 seconds
   were refused with status 429. The server function must wait and try again after a 429,
   as `paxa.py` in the lesson builder does.
4. **Field names of the Paxa answer:** `text`, `words[].text`, `words[].start`,
   `words[].end`. The client `supabase/functions/_shared/stt.ts` reads these names.
