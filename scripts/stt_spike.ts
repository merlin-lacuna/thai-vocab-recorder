// Sends clips to ElevenLabs and Paxa and prints the text and the timings.
// Run (Node 24 or later): node scripts/stt_spike.ts <clip> [<clip> ...]
// A JSON file with the same name as a clip, with a field "thai", gives the target text.
// RAW=1 prints the complete answer of each service for the first clip.
import { readFile } from "node:fs/promises";
import { basename } from "node:path";
import { elevenlabsStt, paxaStt } from "../supabase/functions/_shared/stt.ts";

let first = true;
for (const path of process.argv.slice(2)) {
  const audio = new Blob([await readFile(path)]);
  const name = basename(path);
  console.log(`\n=== ${name}`);
  try {
    console.log("target:", JSON.parse(await readFile(path.replace(/\.[^.]+$/, ".json"), "utf8")).thai ?? "");
  } catch { /* a clip without a JSON file */ }
  const calls = [
    ["elevenlabs", () => elevenlabsStt(audio, process.env.ELEVENLABS_API_KEY!, name)],
    ["paxa", () => paxaStt(audio, process.env.PAXA_API_KEY!, name)],
  ] as const;
  for (const [service, call] of calls) {
    try {
      const r = await call();
      console.log(`${service}: ${r.text}`);
      console.log("  " + r.pieces.map((p) => `${p.text}[${p.start.toFixed(2)}-${p.end.toFixed(2)}]`).join(" "));
      if (first && process.env.RAW) console.log("  RAW:", JSON.stringify(r.raw).slice(0, 1500));
    } catch (e) { console.log(`${service}: FAILED ${e}`); }
  }
  first = false;
}
