-- Pronunciation practice app (practice/). Design: docs/plans/2026-12-12-practice-app-design.md
--
-- practice_attempts: one row for each attempt. The app inserts the row with audio_path;
--   the Edge Function "practice" fills in the transcriptions; the app sets self_score.
-- Attempt clips: "<user id>/practice/<attempt id>.wav" in the bucket "vocab-audio".
--   The function deletes clips older than 30 days and sets audio_path to null.

create table if not exists public.practice_attempts (
    id                uuid primary key default gen_random_uuid(),
    user_id           uuid not null default auth.uid() references auth.users (id) on delete cascade,
    item_id           uuid not null references public.vocab_items (id) on delete cascade,
    created_at        timestamptz not null default now(),
    self_score        smallint check (self_score between 1 and 5),
    audio_path        text,
    elevenlabs_text   text,
    elevenlabs_match  boolean,
    elevenlabs_error  text,
    paxa_text         text,
    paxa_match        boolean,
    paxa_error        text,
    explanation       text,
    word_times        jsonb          -- [[start, end], ...] one pair for each word of the item
);

create index if not exists practice_attempts_item
    on public.practice_attempts (user_id, item_id, created_at desc);

alter table public.practice_attempts enable row level security;

drop policy if exists "own practice attempts" on public.practice_attempts;
create policy "own practice attempts" on public.practice_attempts
    for all to authenticated
    using (user_id = auth.uid())
    with check (user_id = auth.uid());

-- Word split of a phrase (["ไป", "กิน", "ข้าว"]; one entry for a single word) and the word
-- timings of the model recording ([[start, end], ...]). The "practice" function writes
-- both once, from the Paxa transcription of the model recording.
alter table public.vocab_items add column if not exists word_split jsonb;
alter table public.vocab_items add column if not exists native_word_times jsonb;

-- Views store their own column names: recreate the view that lists all columns.
drop view if exists public.vocab_active;
create view public.vocab_active with (security_invoker = true) as
    select * from public.vocab_items
    where deleted_at is null and quality = 'ok';

-- Statistics for each item. The "recent" columns use the last five scored attempts.
create or replace view public.practice_stats with (security_invoker = true) as
    with ranked as (
        select a.*, row_number() over (partition by a.item_id order by a.created_at desc) as n
        from public.practice_attempts a
        where a.self_score is not null
    )
    select item_id,
           count(*)                                                    as attempts,
           round(avg(self_score), 2)                                   as avg_score,
           round(avg(self_score) filter (where n <= 5), 2)             as recent_score,
           count(*) filter (where elevenlabs_match)                    as elevenlabs_matches,
           count(*) filter (where elevenlabs_match is not null)        as elevenlabs_checked,
           count(*) filter (where paxa_match)                          as paxa_matches,
           count(*) filter (where paxa_match is not null)              as paxa_checked,
           count(*) filter (where n <= 5 and (elevenlabs_match is false or paxa_match is false))
                                                                       as recent_mismatches,
           count(*) filter (where n <= 5)                              as recent_attempts,
           max(created_at)                                             as last_attempt_at
    from ranked
    group by item_id;
