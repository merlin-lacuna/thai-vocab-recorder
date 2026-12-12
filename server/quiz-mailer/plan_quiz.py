#!/usr/bin/env python3
"""Plans today's quiz emails. Runs shortly after midnight (Asia/Bangkok) and after a boot.

The send times per weekday are in the Supabase table quiz_schedule. This planner asks the
Edge Function for today's plan and creates one one-time systemd timer for each send time.
Each timer starts the mail job thai-quiz-mailer.service (send_quiz.py), which sends one email.

The work has two steps, which run with different rights (see thai-quiz-planner.service):

  plan_quiz.py fetch <file>   runs as the user "thaiquiz"
      GET <QUIZ_FUNCTION_URL>?action=plan, decide what to do, write the decision to <file>.
      This step uses the network and the send code. It has no rights over systemd.

  plan_quiz.py apply <file>   runs as root
      Read the decision, check its form, and call systemd. This step uses no network.
      It accepts two things only: start the mail service now (yes or no), and a list of
      at most 8 checked UTC times, for the one-time timers "thai-quiz-send-today-1" to "-8".

The planner writes one log line per run and exits with status 1 on an error.
Only the Python standard library is used.
"""

import json
import os
import re
import subprocess
import sys
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

import send_quiz

TIMER_UNIT = "thai-quiz-send-today"
MAIL_SERVICE = "thai-quiz-mailer.service"
SYSTEMCTL = "/usr/bin/systemctl"
SYSTEMD_RUN = "/usr/bin/systemd-run"
AT_UTC_FORMAT = "%Y-%m-%d %H:%M:%S"
MAX_TIMERS = 8  # the largest number of send times on one day
AT_UTC_PATTERN = re.compile(r"^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$")


def send_moment_utc(date, send_time, time_zone):
    """The send moment as UTC. Example: "2026-11-17", "07:00", "Asia/Bangkok" -> 2026-11-17 00:00 UTC."""
    local = datetime.strptime(f"{date} {send_time[:5]}", "%Y-%m-%d %H:%M").replace(tzinfo=ZoneInfo(time_zone))
    return local.astimezone(timezone.utc)


def send_times(plan):
    """The send times of today, as "HH:MM" texts, earliest first.

    The Edge Function gives a list in "send_times". An older version of the function gives
    one time in "send_time"."""
    times = plan.get("send_times")
    if not times:
        times = [plan.get("send_time") or "07:00"]
    return sorted({str(time)[:5] for time in times})


def sent_today(plan, slots):
    """The number of quiz emails already sent today.

    The Edge Function gives the number in "sent_today". An older version gives only
    "already_sent" and sends one email per day, so "true" counts as all emails sent."""
    if "sent_today" in plan:
        return int(plan["sent_today"])
    return slots if plan.get("already_sent") else 0


def decide(plan, now_utc):
    """Turns the plan from the Edge Function into a decision:
    {"start_now": bool, "at_utc": [UTC times of the one-time timers], "log": str}."""
    day = f"{plan.get('day_name', '')} {plan.get('date', '')}".strip()
    if not plan.get("send"):
        return {"start_now": False, "at_utc": [],
                "log": f"no email today ({day}): the schedule has no quiz for this day"}
    zone = plan["time_zone"]
    times = send_times(plan)
    if len(times) > MAX_TIMERS:
        raise ValueError(f"the plan has {len(times)} send times; the planner accepts {MAX_TIMERS}")
    sent = sent_today(plan, len(times))
    moments = [(time, send_moment_utc(plan["date"], time, zone)) for time in times]
    past = [time for time, moment in moments if moment <= now_utc]
    future = [(time, moment) for time, moment in moments if moment > now_utc]
    if sent >= len(times):
        return {"start_now": False, "at_utc": [],
                "log": f"no email today ({day}): all {len(times)} quiz emails of today were already sent"}
    # A send time that has passed without its email (for example, the server was off):
    # one email goes out now. The Edge Function allows one email per passed send time.
    start_now = sent < len(past)
    parts = []
    if future:
        parts.append("quiz email at " + ", ".join(time for time, _ in future) + f" {zone}")
    if start_now:
        parts.append(f"starting now: {len(past)} send times have passed and {sent} emails were sent")
    if not parts:
        parts.append("all send times of today have passed and their emails were sent")
    return {
        "start_now": start_now,
        "at_utc": [moment.strftime(AT_UTC_FORMAT) for _, moment in future],
        "log": f"planned ({day}): " + "; ".join(parts),
    }


def fetch(path, env, now_utc=None):
    """Step 1 (user thaiquiz): asks for today's plan and writes the decision to [path]."""
    settings = {
        "QUIZ_SEND_TOKEN": env.get("QUIZ_SEND_TOKEN", "").strip(),
        "QUIZ_FUNCTION_URL": env.get("QUIZ_FUNCTION_URL", "").strip() or send_quiz.DEFAULT_FUNCTION_URL,
    }
    if not settings["QUIZ_SEND_TOKEN"]:
        raise ValueError("missing settings: QUIZ_SEND_TOKEN")
    plan = send_quiz.call_function(settings, "GET", {"action": "plan"})
    decision = decide(plan, now_utc or datetime.now(timezone.utc))
    with open(path, "w", encoding="utf-8") as file:
        json.dump(decision, file)


def read_decision(path):
    """Reads the decision file and rejects every form that step 1 does not write."""
    # O_NOFOLLOW: the file is written by the unprivileged step; a link is not accepted.
    descriptor = os.open(path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0))
    with os.fdopen(descriptor, encoding="utf-8") as file:
        decision = json.loads(file.read(4000))
    start_now = decision.get("start_now")
    at_utc = decision.get("at_utc")
    if not isinstance(start_now, bool):
        raise ValueError("the decision file has no valid start_now value")
    if not isinstance(at_utc, list) or len(at_utc) > MAX_TIMERS:
        raise ValueError("the decision file has no valid list of timer times")
    for value in at_utc:
        if not isinstance(value, str) or not AT_UTC_PATTERN.match(value):
            raise ValueError("the decision file has a timer time in a wrong form")
        datetime.strptime(value, AT_UTC_FORMAT)  # rejects e.g. month 13
    log = str(decision.get("log", ""))[:300].replace("\n", " ")
    return start_now, at_utc, log


def timer_names():
    """Every unit name that a planner run can have created: one per send time, and the
    name without a number from the version with one send time per day."""
    return [TIMER_UNIT] + [f"{TIMER_UNIT}-{number}" for number in range(1, MAX_TIMERS + 1)]


def timer_commands(at_utc):
    """The systemd calls that replace the one-time timers with one timer per time in [at_utc]."""
    commands = []
    # Remove the timers of an earlier planner run of the same day. Fails when none exists.
    for name in timer_names():
        commands.append(([SYSTEMCTL, "stop", f"{name}.timer"], False))
        commands.append(([SYSTEMCTL, "reset-failed", f"{name}.timer", f"{name}.service"], False))
    for number, moment in enumerate(at_utc, start=1):
        commands.append(([
            SYSTEMD_RUN, "--quiet", f"--unit={TIMER_UNIT}-{number}",
            f"--on-calendar={moment} UTC",
            "--timer-property=AccuracySec=1s",
            "--timer-property=RemainAfterElapse=no",
            "--description=Start the Thai quiz mail job at one of today's send times",
            SYSTEMCTL, "start", MAIL_SERVICE,
        ], True))
    return commands


def apply(path, run=subprocess.run):
    """Step 2 (root): reads the decision and calls systemd. Returns the log line."""
    start_now, at_utc, log = read_decision(path)
    for command, must_succeed in timer_commands(at_utc):
        run(command, check=must_succeed, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL if not must_succeed else None)
    if start_now:
        run([SYSTEMCTL, "start", "--no-block", MAIL_SERVICE], check=True)
    return log


def main(argv):
    try:
        if len(argv) != 3 or argv[1] not in ("fetch", "apply"):
            raise ValueError("usage: plan_quiz.py fetch|apply <decision file>")
        if argv[1] == "fetch":
            fetch(argv[2], os.environ)
        else:
            print(apply(argv[2]))
    except Exception as error:  # one log line for every kind of failure
        print(f"error: {type(error).__name__}: {error}")
        sys.exit(1)


if __name__ == "__main__":
    main(sys.argv)
