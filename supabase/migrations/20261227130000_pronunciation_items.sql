-- The pronunciation list of the practice app (practice/).
--
-- Remembering a word and pronouncing it well are two different skills, so this table is
-- separate from the vocabulary (vocab_items):
--   * It has its own copy of the text, the romanization, the meaning and the model recording.
--     A later change or deletion in the vocabulary does not change it, and the reverse.
--   * An entry can come from the vocabulary, or the user types it in the practice app.
--   * Quiz answers (quiz_events) have no effect on this table.
--   * removed_at: the user took the entry out of the list. Its scores stay in
--     practice_attempts. Adding the same text again clears removed_at.
-- The Edge Function "practice" adds entries and makes the model recordings.

create table if not exists public.pronunciation_items (
    id                   uuid primary key default gen_random_uuid(),
    user_id              uuid not null default auth.uid() references auth.users (id) on delete cascade,
    thai                 text not null,
    -- The Thai letters, marks and digits only, as normalize() in functions/_shared/compare.ts.
    thai_key             text not null generated always as
                         (regexp_replace(normalize(thai, NFC), '[^ก-๎๐-๙0-9]|ฯ', '', 'g')) stored,
    romanization         text,
    english              text,
    note                 text,       -- for example the similar words that a phrase trains
    entry_type           text,
    native_audio_path    text,
    native_audio_source  text,
    word_split           jsonb,
    native_word_times    jsonb,
    added_at             timestamptz not null default now(),
    removed_at           timestamptz,
    check (thai_key <> ''),
    unique (user_id, thai_key)
);

alter table public.pronunciation_items enable row level security;

drop policy if exists "own pronunciation items" on public.pronunciation_items;
create policy "own pronunciation items" on public.pronunciation_items
    for all to authenticated
    using (user_id = auth.uid())
    with check (user_id = auth.uid());

-- Attempts now belong to entries of this table. The key to vocab_items is removed. There is
-- no new key, so that the app version before this change can still save attempts.
alter table public.practice_attempts drop constraint if exists practice_attempts_item_id_fkey;

-- The items practised before this change keep their id, so their scores stay in the
-- statistics. They are not in the list: the user chooses its content.
insert into public.pronunciation_items (id, user_id, thai, romanization, english, entry_type, removed_at)
    select v.id, v.user_id, v.thai, v.romanization, v.english, v.entry_type, now()
    from public.vocab_items v
    where v.thai is not null and exists (select 1 from public.practice_attempts a where a.item_id = v.id)
    on conflict do nothing;
