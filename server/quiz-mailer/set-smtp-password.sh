#!/bin/bash
# Asks for a new Google app password, stores it as SMTP_PASS in /etc/thai-quiz/env,
# starts the mail job once, and shows the last lines of its log.
# The password is not shown on the screen and is not written to any other file.
set -u
ENV_FILE=/etc/thai-quiz/env

read -rsp "New app password (the screen shows no characters): " PASSWORD
echo
PASSWORD=${PASSWORD// /}
if ! [[ $PASSWORD =~ ^[a-z]{16}$ ]]; then
    echo "Not stored: a Google app password has 16 letters. You entered ${#PASSWORD} characters."
    exit 1
fi

sed -i "s|^SMTP_PASS=.*|SMTP_PASS=$PASSWORD|" "$ENV_FILE"
unset PASSWORD
echo "Stored the new password. Starting the mail job..."
systemctl start thai-quiz-mailer.service
journalctl -u thai-quiz-mailer -n 5 --no-pager
