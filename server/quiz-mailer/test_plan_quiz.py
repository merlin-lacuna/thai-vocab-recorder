"""Tests for plan_quiz.py. Run:  python3 -m unittest -v  (in this folder)

The tests replace the network call and the systemd calls.
"""

import json
import os
import tempfile
import unittest
from datetime import datetime, timezone
from unittest import mock

import plan_quiz

PLAN = {
    "date": "2026-11-17", "day_name": "Tuesday", "time_zone": "Asia/Bangkok",
    "send": True, "send_time": "07:00", "already_sent": False,
}


def utc(hour, minute=0, day=16):
    return datetime(2026, 11, day, hour, minute, tzinfo=timezone.utc)


class TimeZoneTest(unittest.TestCase):
    def test_bangkok_0700_is_midnight_utc(self):
        self.assertEqual(
            datetime(2026, 11, 17, 0, 0, tzinfo=timezone.utc),
            plan_quiz.send_moment_utc("2026-11-17", "07:00", "Asia/Bangkok"),
        )

    def test_send_time_with_seconds_is_accepted(self):
        self.assertEqual(
            datetime(2026, 11, 17, 11, 30, tzinfo=timezone.utc),
            plan_quiz.send_moment_utc("2026-11-17", "18:30:00", "Asia/Bangkok"),
        )


THREE = dict(PLAN, send_times=["07:00", "13:00", "18:00"], sent_today=0)


class DecideTest(unittest.TestCase):
    def test_three_future_times_give_three_timers(self):
        decision = plan_quiz.decide(THREE, now_utc=utc(17, 5))  # 00:05 in Bangkok
        self.assertFalse(decision["start_now"])
        self.assertEqual(
            ["2026-11-17 00:00:00", "2026-11-17 06:00:00", "2026-11-17 11:00:00"], decision["at_utc"])
        self.assertIn("07:00, 13:00, 18:00 Asia/Bangkok", decision["log"])

    def test_a_passed_time_without_its_email_starts_the_mail_job_now(self):
        # 14:00 in Bangkok, no email sent: one email now, and a timer for 18:00.
        decision = plan_quiz.decide(THREE, now_utc=utc(7, 0, day=17))
        self.assertTrue(decision["start_now"])
        self.assertEqual(["2026-11-17 11:00:00"], decision["at_utc"])
        self.assertIn("starting now", decision["log"])

    def test_passed_times_with_their_emails_start_nothing(self):
        # 14:00 in Bangkok, two emails sent: only the timer for 18:00.
        decision = plan_quiz.decide(dict(THREE, sent_today=2), now_utc=utc(7, 0, day=17))
        self.assertFalse(decision["start_now"])
        self.assertEqual(["2026-11-17 11:00:00"], decision["at_utc"])

    def test_all_emails_sent(self):
        decision = plan_quiz.decide(dict(THREE, sent_today=3), now_utc=utc(7, 0, day=17))
        self.assertEqual((False, []), (decision["start_now"], decision["at_utc"]))
        self.assertIn("already sent", decision["log"])

    def test_no_quiz_on_this_weekday(self):
        decision = plan_quiz.decide(dict(THREE, send=False), now_utc=utc(17, 5))
        self.assertEqual((False, []), (decision["start_now"], decision["at_utc"]))
        self.assertIn("no email today", decision["log"])

    def test_times_are_sorted_and_a_double_time_counts_once(self):
        plan = dict(THREE, send_times=["18:00:00", "07:00", "07:00"])
        decision = plan_quiz.decide(plan, now_utc=utc(17, 5))
        self.assertEqual(["2026-11-17 00:00:00", "2026-11-17 11:00:00"], decision["at_utc"])

    def test_too_many_send_times_are_an_error(self):
        plan = dict(THREE, send_times=[f"{hour:02d}:00" for hour in range(9)])
        with self.assertRaisesRegex(ValueError, "9 send times"):
            plan_quiz.decide(plan, now_utc=utc(17, 5))

    # The answer of the older Edge Function: one time, and "already_sent".
    def test_old_answer_with_one_future_time(self):
        decision = plan_quiz.decide(PLAN, now_utc=utc(17, 5))
        self.assertEqual((False, ["2026-11-17 00:00:00"]), (decision["start_now"], decision["at_utc"]))

    def test_old_answer_with_a_passed_time(self):
        decision = plan_quiz.decide(PLAN, now_utc=utc(3, 0, day=17))  # 10:00 in Bangkok
        self.assertEqual((True, []), (decision["start_now"], decision["at_utc"]))

    def test_old_answer_already_sent(self):
        decision = plan_quiz.decide(dict(PLAN, already_sent=True), now_utc=utc(17, 5))
        self.assertEqual((False, []), (decision["start_now"], decision["at_utc"]))
        self.assertIn("already sent", decision["log"])


class FetchAndApplyTest(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.path = os.path.join(self.folder.name, "plan.json")
        self.calls = []

    def tearDown(self):
        self.folder.cleanup()

    def run_command(self, command, **kwargs):
        self.calls.append(command)

    def write(self, decision):
        with open(self.path, "w", encoding="utf-8") as file:
            json.dump(decision, file)

    def created(self):
        return [call for call in self.calls if call[0] == "/usr/bin/systemd-run"]

    def test_fetch_writes_the_decision(self):
        with mock.patch.object(plan_quiz.send_quiz, "call_function", return_value=THREE) as call:
            plan_quiz.fetch(self.path, {"QUIZ_SEND_TOKEN": "token-for-test"}, now_utc=utc(17, 5))
        self.assertEqual({"action": "plan"}, call.call_args.args[2])
        with open(self.path, encoding="utf-8") as file:
            self.assertEqual(3, len(json.load(file)["at_utc"]))

    def test_fetch_needs_the_send_code(self):
        with self.assertRaisesRegex(ValueError, "QUIZ_SEND_TOKEN"):
            plan_quiz.fetch(self.path, {})

    def test_apply_removes_the_old_timers_and_creates_one_per_time(self):
        self.write({"start_now": False, "log": "planned",
                    "at_utc": ["2026-11-17 00:00:00", "2026-11-17 06:00:00", "2026-11-17 11:00:00"]})
        self.assertEqual("planned", plan_quiz.apply(self.path, run=self.run_command))
        stopped = [call[2] for call in self.calls if call[:2] == ["/usr/bin/systemctl", "stop"]]
        self.assertIn("thai-quiz-send-today.timer", stopped)  # the name of the one-time-per-day version
        self.assertIn("thai-quiz-send-today-1.timer", stopped)
        self.assertIn("thai-quiz-send-today-8.timer", stopped)
        created = self.created()
        self.assertEqual(3, len(created))
        self.assertIn("--unit=thai-quiz-send-today-2", created[1])
        self.assertIn("--on-calendar=2026-11-17 06:00:00 UTC", created[1])
        self.assertEqual(["/usr/bin/systemctl", "start", "thai-quiz-mailer.service"], created[1][-3:])
        # Every old timer is removed before the first new timer is created.
        self.assertGreater(self.calls.index(created[0]), max(
            index for index, call in enumerate(self.calls) if call[:2] == ["/usr/bin/systemctl", "stop"]))

    def test_apply_start_now_starts_the_mail_service_after_the_timers(self):
        self.write({"start_now": True, "at_utc": ["2026-11-17 11:00:00"], "log": "starting now"})
        plan_quiz.apply(self.path, run=self.run_command)
        self.assertEqual(["/usr/bin/systemctl", "start", "--no-block", "thai-quiz-mailer.service"], self.calls[-1])
        self.assertEqual(1, len(self.created()))

    def test_apply_without_times_creates_no_timer(self):
        self.write({"start_now": False, "at_utc": [], "log": "no email today"})
        self.assertEqual("no email today", plan_quiz.apply(self.path, run=self.run_command))
        self.assertEqual([], self.created())
        self.assertNotIn(["/usr/bin/systemctl", "start", "--no-block", "thai-quiz-mailer.service"], self.calls)

    def test_apply_rejects_wrong_forms(self):
        for decision in (
            {"start_now": "yes", "at_utc": []},
            {"start_now": False, "at_utc": "2026-11-17 00:00:00"},
            {"start_now": False, "at_utc": ["2026-11-17 00:00:00 UTC; rm -rf /"]},
            {"start_now": False, "at_utc": ["2026-13-40 00:00:00"]},
            {"start_now": False, "at_utc": [None]},
            {"start_now": False, "at_utc": ["2026-11-17 00:00:00"] * 9},
            {"action": "timer", "at_utc": "2026-11-17 00:00:00"},  # the form of the older planner
        ):
            self.write(decision)
            with self.assertRaises(ValueError):
                plan_quiz.apply(self.path, run=self.run_command)
        self.assertEqual([], self.calls)


if __name__ == "__main__":
    unittest.main()
