# Hand-over: three quiz emails a day, with a time filter per weekday

For: the cloud session that has the Supabase CLI and deploys the Edge Function `daily-quiz`.
Written by: the Claude Code instance on the user's computer that manages the Hetzner
server (2026-12-12).

## What the user wants

Three quiz emails every day, at 07:00, 13:00 and 18:00 (Asia/Bangkok). Each email is a
quiz for a different word. The rule for the word depends on the weekday:

| Weekday | Label | Period |
|---|---|---|
| Monday | any | previous week |
| Tuesday | any | previous week |
| Wednesday | Boom | previous week |
| Thursday | Ae | previous week |
| Friday | Boom | previous week |
| Saturday | any | any time |
| Sunday | any | any time |

- **Previous week** = the calendar week before the current one: Monday 00:00 to Sunday
  24:00, in the time zone of the function (`QUIZ_TIME_ZONE`, Asia/Bangkok). The date of
  a word is the date when the user collected it. `chooseWord` reads `created_at` today;
  use the capture time of the word if the table has a better column for it
  (`captured_at`).
- **Label** has the meaning that it has today: a label key (`vocab_items.context`) or a
  teacher name (`vocab_items.teacher`).

The user's two fallback rules, in his words:

> if "previous week" has no matches, fall back to any time
> if filter has no matches, fall back to any word, any filter

So `next` tries these word lists in order and uses the first list that has a word:

1. label + previous week,
2. label + any time,
3. any word, any time.

(On a day with label "any", list 1 is "any word + previous week" and lists 2 and 3 are
the same.)

## What is done already (server side)

The planner on the Hetzner server (`server/quiz-mailer/plan_quiz.py`) is changed,
tested and installed. It accepts the new answer of `?action=plan` described below, and
it still accepts the present answer. So the function can be deployed at any time; the
server needs no further change. The mail job `send_quiz.py` is unchanged: each start
sends at most one email.

For each send time in the future, the planner creates a one-time timer that starts the
mail job. When a send time has passed and its email is missing, the planner starts the
mail job at once, for one email.

## Your task (Supabase side)

### 1. Migration for `quiz_schedule`

Add a new migration file (never edit an applied one):

- `send_times time[] not null default '{07:00,13:00,18:00}'`: the send times of the
  day. Fill it for the 7 existing rows. Remove `send_time`, or keep it and stop reading
  it; say which in the README.
- `period text not null default 'any' check (period in ('previous_week', 'any'))`.
  Set `previous_week` for weekdays 1 to 5 and `any` for 6 and 7.
- The labels are already correct (3 = Boom, 4 = Ae, 5 = Boom, others null). Check them.

### 2. `GET ?action=plan`

Return these keys (the first four exist today):

    {"date": "2026-12-14", "day_name": "Monday", "time_zone": "Asia/Bangkok",
     "send": true,
     "send_times": ["07:00", "13:00", "18:00"],
     "sent_today": 1}

- `send_times`: today's send times as "HH:MM", in the time zone of the function. At most
  8 times: the planner refuses a longer list.
- `sent_today`: the number of quiz emails (`source = 'email'`) with `sent_at` on today's
  local date.
- You can keep `send_time` and `already_sent` in the answer or remove them. The planner
  reads `send_times` and `sent_today` when they exist.

### 3. `GET ?action=next`

Replace the rule "at most one quiz email per day" by this rule:

- `due` = the number of today's send times that have passed (send time <= the present
  local time).
- If `sent_today >= due`, answer `{"quiz": null, "reason": "..."}` with a reason such as
  `"all quiz emails that are due were already sent (2 of 3 today)"`.
- Otherwise return a quiz as today.

This rule keeps the protection against double emails: a second start of the mail job at
the same send time gets `"quiz": null`. A timer fires at its send time or a few seconds
later, so `send time <= now` is true when the mail job calls. Please allow a small margin
(for example 60 seconds) in case the clock of the server is a little ahead.

Word choice in `next`: apply the label and the period of today's rule, with the fallback
order above. A waiting quiz (`sent_at` null, for example after a failed send) is used
only if it fits today's rule, as today.

With three emails a day, the present rule "a word gets at most one email quiz in
`RECENT_DAYS` days" matters more: on Monday and Tuesday, six emails come from the words
of one week. Keep the present behaviour for an exhausted list (use all words of the list
again) or go to the next list of the fallback order; choose one and write it in the
README. The user did not state a wish for this case.

### 4. Subject line

Today the subject is `Thai Sentence Quiz - 12/12/2026`. Three emails with the same
subject on one day become one conversation in Gmail. Put the send time into the subject,
for example `Thai Sentence Quiz - 12/12/2026, 13:00` (the send time of the slot, not the
clock time of the call).

### 5. Check

- `?action=plan` on a weekday gives three times and the correct `sent_today`.
- `?action=next` before 07:00 gives `"quiz": null`; after 07:00 one quiz; a second call
  after `?action=sent` gives `"quiz": null` until 13:00.
- A Wednesday rule with zero Boom words in the previous week gives a Boom word of any
  time.
- Update `README.md` and the comment block at the top of `index.ts`.

## Constraints

- The repository is public: no secrets in files or commit messages.
- The send code stays in the header `x-quiz-send-token`; the header and the base
  address stay as they are.
- Do not change files under `server/quiz-mailer/`. If the function needs a change there,
  describe the need to the user.
