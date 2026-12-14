// Supabase Edge Function "read-sign"
//
// Reads the Thai phrases on a photo of a sign (Photo mode of the phone app).
// Design: docs/plans/2026-12-12-sign-photo-design.md
//
// Input:  POST {"image": "<base64 JPEG>"} (with the user's login token)
// Output: {"phrases": [{"thai": "...", "english": "...", "box": {"x", "y", "w", "h"}}]}
//         Box values are fractions (0 to 1) of the image width and height: x and y are
//         the top-left corner, w and h the width and height.
// The function stores nothing. The phone shows the phrases, and the user selects which
// phrases to save.
//
// Secrets (Supabase dashboard -> Edge Functions -> Secrets):
//   ANTHROPIC_API_KEY   required
// Optional:
//   READ_MODEL          default "claude-opus-5-5"
//   READ_EFFORT         default "medium"

import { createClient } from "npm:@supabase/supabase-js@2";
import Anthropic from "npm:@anthropic-ai/sdk";
import { cleanPhrases, SIGN_SCHEMA } from "../_shared/sign.ts";

const PROMPT = `The image is a photo of a sign, menu, label or notice in Thailand. An English
speaker who learns Thai took the photo and wants to save phrases from it as vocabulary.

Return every separate Thai phrase on the sign:
- One entry per phrase: a line or block of text with one meaning (for example a shop name,
  a product, an instruction). Do not split a phrase into single words.
- thai: the Thai script exactly as printed. Leave out entries without Thai script
  (English-only text, numbers, prices).
- english: the meaning in at most five words.
- box: the smallest rectangle around the phrase, as fractions of the image width and
  height: x and y of the top-left corner, w and h the width and height.
If the image contains no Thai text, return an empty list.`;

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

// Created once per instance. Reads ANTHROPIC_API_KEY from the environment.
// 75 s limit and no retry, so the server answers before the phone stops
// waiting (90 s).
let anthropic: Anthropic | null = null;

// deno-lint-ignore no-explicit-any
async function readSign(image: string): Promise<any> {
  anthropic ??= new Anthropic({ timeout: 75_000, maxRetries: 0 });
  const response = await anthropic.beta.messages.create({
    model: Deno.env.get("READ_MODEL") ?? "claude-opus-5-5",
    max_tokens: 4000,
    // If a safety classifier declines, the API re-runs the request on a fallback model.
    betas: ["server-side-fallback-2026-07-01"],
    fallbacks: "default",
    output_config: {
      effort: (Deno.env.get("READ_EFFORT") ?? "medium") as "low" | "medium" | "high" | "xhigh" | "max",
      // deno-lint-ignore no-explicit-any
      format: { type: "json_schema", schema: SIGN_SCHEMA as any },
    },
    messages: [{
      role: "user",
      content: [
        { type: "image", source: { type: "base64", media_type: "image/jpeg", data: image } },
        { type: "text", text: PROMPT },
      ],
    }],
  });
  if (response.stop_reason === "refusal") throw new Error("Claude declined the request");
  if (response.stop_reason === "max_tokens") throw new Error("Claude answer was cut off");
  let text = "";
  for (const block of response.content) {
    if (block.type === "text") text += block.text;
  }
  if (!text) throw new Error("Claude returned no text");
  return JSON.parse(text);
}

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "Use POST" }, 405);
  const auth = req.headers.get("Authorization");
  if (!auth) return json({ error: "Not signed in" }, 401);

  const supabase = createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_ANON_KEY")!,
    { global: { headers: { Authorization: auth } } },
  );
  const { data: { user } } = await supabase.auth.getUser(auth.replace(/^Bearer\s+/i, ""));
  if (!user) return json({ error: "Not signed in" }, 401);

  let image: unknown;
  try {
    const body = await req.json();
    image = body?.image;
  } catch {
    return json({ error: "Body must be JSON" }, 400);
  }
  if (typeof image !== "string" || image === "") return json({ error: "image is missing" }, 400);

  try {
    const parsed = await readSign(image);
    return json({ phrases: cleanPhrases(parsed?.phrases) });
  } catch (e) {
    return json({ error: e instanceof Error ? e.message : String(e) }, 502);
  }
});
