-- Quiz answers: times over 3 minutes do not count, and each quiz can be finished once.
--
-- quiz_events.time_valid:     false = the answer time (answered_at - asked_at) does not count:
--                             it is over 3 minutes (the quiz stayed open), or the answer had
--                             no timer. Use only rows with time_valid for time statistics.
--                             The answer itself (correct) still counts.
-- email_quizzes.completed_at: when the quiz got its first correct answer. The Edge Function
--                             "daily-quiz" refuses a quiz with completed_at (HTTP 409).

alter table public.quiz_events
    add column if not exists time_valid boolean not null default true;

update public.quiz_events set time_valid = false
where time_valid and (answered_at - asked_at > interval '3 minutes' or quiz_type = 'email_sentence');

alter table public.email_quizzes
    add column if not exists completed_at timestamptz;

-- Quizzes finished before this change: quiz_events has no quiz id, so match the word and
-- the text of the correct sentence.
update public.email_quizzes q set completed_at = d.at
from (
    select q2.id, min(e.answered_at) as at
    from public.email_quizzes q2
    join public.quiz_events e
      on e.user_id = q2.user_id and e.item_id = q2.item_id and e.correct and e.answered_at >= q2.created_at
    where exists (
        select 1 from jsonb_array_elements(q2.options) o
        where (o ->> 'correct')::boolean and o ->> 'thai' = e.answer
    )
    group by q2.id
) d
where d.id = q.id and q.completed_at is null;
