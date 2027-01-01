#!/bin/sh
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0

set -eu

runner=$1
work=$(mktemp -d)
progress=$work/progress
lock=$work/lock
output=$work/heartbeat.log
child_pid=$work/child.pid
locked=$work/locked

cleanup() {
    rm -rf "$work"
}
trap cleanup EXIT INT TERM

: > "$progress"

(
    exec 9>"$lock"
    flock -w 5 9
    : > "$locked"
    exec sh "$runner" interrupted 1 "$progress" \
        timeout --kill-after=1 60 \
        sh -c 'echo $$ > "$1"; exec sleep 60' sh "$child_pid"
) 2>"$output" &
wrapper_pid=$!

attempt=0
while [ ! -f "$locked" ] && [ "$attempt" -lt 50 ]; do
    sleep 0.1
    attempt=$((attempt + 1))
done
[ -f "$locked" ] || { echo "supervised process did not start" >&2; exit 1; }

attempt=0
while [ ! -f "$child_pid" ] && [ "$attempt" -lt 50 ]; do
    sleep 0.1
    attempt=$((attempt + 1))
done
[ -f "$child_pid" ] || { echo "supervised child did not start" >&2; exit 1; }
supervised_pid=$(cat "$child_pid")

sleep 1.5
heartbeats_before=$(awk '/^heartbeat / { count++ } END { print count + 0 }' "$output")
[ "$heartbeats_before" -gt 0 ] || {
    echo "expected heartbeat before interruption" >&2
    exit 1
}

kill -TERM "$wrapper_pid"
set +e
wait "$wrapper_pid"
wrapper_status=$?
set -e
[ "$wrapper_status" -ne 0 ] || {
    echo "interrupted wrapper exited successfully" >&2
    exit 1
}

attempt=0
while kill -0 "$supervised_pid" 2>/dev/null && [ "$attempt" -lt 50 ]; do
    sleep 0.1
    attempt=$((attempt + 1))
done
if kill -0 "$supervised_pid" 2>/dev/null; then
    echo "supervised process remained alive" >&2
    exit 1
fi

flock -n "$lock" true || {
    echo "lock remained held after interruption" >&2
    exit 1
}

sleep 1.5
heartbeats_after=$(awk '/^heartbeat / { count++ } END { print count + 0 }' "$output")
[ "$heartbeats_after" -eq "$heartbeats_before" ] || {
    echo "heartbeat output continued after interruption" >&2
    exit 1
}

echo "heartbeat interruption regression passed"
