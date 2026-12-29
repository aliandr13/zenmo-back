#!/usr/bin/env bash
# Backs up the prod database: pg_dump from the postgres container -> restic (encrypted) -> Backblaze B2.
# Run by zenmo-backup.service, which passes the settings of /etc/zenmo-backup.env (see zenmo-backup.env.example).
# Setup and restore: README.md, section 9.
set -Eeuo pipefail
umask 077

: "${RESTIC_REPOSITORY:?must be set}" "${RESTIC_PASSWORD:?must be set}" "${HEALTHCHECK_URL:?must be set}"
APP_DIR="${ZENMO_APP_DIR:-/home/zenmo/app}"
STATE_DIR="${STATE_DIRECTORY:-/var/lib/zenmo-backup}"
DUMP="$STATE_DIR/zenmodb.dump"

# Only the exit status is sent: output of the tools could contain data. An unreachable healthchecks.io doesn't fail
# the backup; the missing ping raises the alert there.
ping_healthcheck() {
    curl -fsS -m 10 --retry 3 -o /dev/null "$HEALTHCHECK_URL/$1" || echo "Could not ping healthchecks.io" >&2
}

finish() {
    local status=$?
    trap - EXIT
    rm -f "$DUMP"
    if ((status == 0)); then echo "Backup finished"; else echo "Backup FAILED (exit status $status)" >&2; fi
    ping_healthcheck "$status"
    exit "$status"
}
trap finish EXIT
trap 'exit 143' TERM
trap 'exit 130' INT

in_postgres() {
    docker compose exec -T postgres "$@"
}

ping_healthcheck start
cd "$APP_DIR"

echo "Dumping the database"
# Not compressed (-Z0): restic compresses, and finds unchanged data only in an uncompressed dump
# shellcheck disable=SC2016 # the container expands the variables
in_postgres sh -c 'exec pg_dump -U "$POSTGRES_USER" -Fc -Z0 "$POSTGRES_DB"' </dev/null >"$DUMP"

echo "Checking the dump"
in_postgres pg_restore --list <"$DUMP" >/dev/null
# --list reads only the table of contents; this reads all the data, so it also finds a truncated dump
in_postgres pg_restore -f /dev/null <"$DUMP"

echo "Uploading"
# Removes only stale locks, e.g. of a run that a reboot interrupted
restic unlock
# Fixed host and file name: "forget" applies the retention per host and path
restic backup --host zenmo --stdin --stdin-filename zenmodb.dump <"$DUMP"
rm -f "$DUMP"

echo "Removing old backups"
# keep-within: all backups of the last 2 days stay, e.g. several made by hand around an upgrade
restic forget --host zenmo --keep-within 2d --keep-daily 7 --keep-weekly 4 --keep-monthly 6 --prune

if [[ "$(date +%u)" == 7 ]]; then
    echo "Checking the repository"
    restic check
fi
