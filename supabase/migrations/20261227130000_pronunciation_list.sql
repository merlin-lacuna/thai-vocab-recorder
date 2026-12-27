-- The pronunciation list of the practice app (practice/).
--
-- Remembering a word and pronouncing it well are two different skills, so this list is
-- separate from the vocabulary:
--   * A row here means "I want to practise the pronunciation of this item". The user adds
--     and removes rows in the practice app. Nothing else writes to this table.
--   * Quiz answers (quiz_events) have no effect on this list, and this list has no effect
--     on the quizzes.
--   * An item that the user deletes in the vocabulary apps (vocab_items.deleted_at) stays
--     in this list. The row in vocab_items still has the text and the model recording.
-- Scores stay in practice_attempts when an item leaves the list.

create table if not exists public.pronunciation_list (
    user_id   uuid not null default auth.uid() references auth.users (id) on delete cascade,
    item_id   uuid not null references public.vocab_items (id) on delete cascade,
    added_at  timestamptz not null default now(),
    primary key (user_id, item_id)     -- an item is in the list at most once
);

alter table public.pronunciation_list enable row level security;

drop policy if exists "own pronunciation list" on public.pronunciation_list;
create policy "own pronunciation list" on public.pronunciation_list
    for all to authenticated
    using (user_id = auth.uid())
    with check (user_id = auth.uid());

-- The items of the list with their texts and labels. In contrast to vocab_active, this view
-- has no condition on deleted_at and quality: see above.
create or replace view public.pronunciation_items with (security_invoker = true) as
    select v.id, v.thai, v.romanization, v.english, v.entry_type, v.context, v.teacher, p.added_at
    from public.pronunciation_list p
    join public.vocab_items v on v.id = p.item_id
    where v.thai is not null;
