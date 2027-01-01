#!/bin/sh
# SPDX-FileCopyrightText: The LineageOS Project
# SPDX-License-Identifier: Apache-2.0

operation=$1
heartbeat_seconds=$2
progress_file=$3
shift 3

started=$(date +%s)
"$@" &
child=$!
heartbeat_pid=

stop_heartbeat() {
    if [ -n "$heartbeat_pid" ]; then
        kill "$heartbeat_pid" 2>/dev/null || true
        wait "$heartbeat_pid" 2>/dev/null || true
        heartbeat_pid=
    fi
}

interrupt_operation() {
    status=$1
    trap '' INT TERM
    if [ -n "$child" ]; then
        kill -TERM "$child" 2>/dev/null || true
        wait "$child" 2>/dev/null || true
        child=
    fi
    stop_heartbeat
    printf '%s interrupted status=%s\n' "$operation" "$status" \
        >> "$progress_file"
    printf 'operation %s interrupted status=%s\n' \
        "$operation" "$status" >&2
    exit "$status"
}

trap 'stop_heartbeat' EXIT
trap 'interrupt_operation 130' INT
trap 'interrupt_operation 143' TERM

(
    sleep_pid=
    trap 'if [ -n "$sleep_pid" ]; then kill "$sleep_pid" 2>/dev/null || true; fi; exit 0' TERM INT
    while kill -0 "$child" 2>/dev/null; do
        sleep "$heartbeat_seconds" &
        sleep_pid=$!
        wait "$sleep_pid" || true
        sleep_pid=
        if kill -0 "$child" 2>/dev/null; then
            completed=$(wc -l < "$progress_file" 2>/dev/null | tr -d ' ')
            elapsed=$(( $(date +%s) - started ))
            printf 'heartbeat operation=%s elapsed=%ss completed=%s\n' \
                "$operation" "$elapsed" "${completed:-0}" >&2
        fi
    done
) &
heartbeat_pid=$!

set +e
wait "$child"
status=$?
set -e
child=

stop_heartbeat
if [ "$status" -eq 0 ]; then
    printf '%s completed\n' "$operation" >> "$progress_file"
else
    printf '%s failed status=%s\n' "$operation" "$status" >> "$progress_file"
    printf 'operation %s failed status=%s\n' "$operation" "$status" >&2
fi
exit "$status"
