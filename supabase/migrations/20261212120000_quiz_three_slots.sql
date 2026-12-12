-- quiz_schedule: several send times per day, and a period filter for the word choice.
--
-- send_times: the local send times of the day (time zone of the function, Asia/Bangkok).
--             Replaces send_time (one time per day), which is removed.
-- period:     'previous_week' = only words collected in the calendar week before the
--             current one (Monday to Sunday); 'any' = words of any time.
--             The function falls back to 'any' when the previous week has no word.

alter table public.quiz_schedule
  add column if not exists send_times time[] not null default '{07:00,13:00,18:00}',
  add column if not exists period text not null default 'any'
    check (period in ('previous_week', 'any'));

update public.quiz_schedule set period = 'previous_week' where weekday between 1 and 5;
update public.quiz_schedule set period = 'any' where weekday in (6, 7);

-- Labels per weekday: Wednesday and Friday Boom, Thursday Ae, all other days any word.
update public.quiz_schedule set label = 'Boom' where weekday in (3, 5);
update public.quiz_schedule set label = 'Ae' where weekday = 4;
update public.quiz_schedule set label = null where weekday in (1, 2, 6, 7);

alter table public.quiz_schedule drop column if exists send_time;
