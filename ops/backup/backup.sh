#!/bin/bash
set -euo pipefail
umask 077
: "${PGHOST:?}" "${PGUSER:?}" "${PGDATABASE:?}" "${PGPASSWORD:?}"
: "${AGE_RECIPIENT:?}" "${BACKUP_BUCKET:?}" "${AWS_DEFAULT_REGION:?}"
[[ "$AGE_RECIPIENT" == age1* ]] || exit 2
export PGCONNECT_TIMEOUT=20 PGSSLMODE=verify-full PGSSLROOTCERT=/etc/ssl/certs/ca-certificates.crt
export AWS_PAGER=""
file=$(mktemp)
trap 'rm -f -- "$file"' EXIT
key="guarani-pos/$(date -u +%Y/%m/%d/%H%M%S)-$(cat /proc/sys/kernel/random/uuid).dump.age"
pg_dump --no-password --format=custom --no-acl --lock-wait-timeout=60s |
  age -r "$AGE_RECIPIENT" > "$file"
unset PGPASSWORD
checksum=$(sha256sum "$file" | cut -d' ' -f1)
aws s3 cp "$file" "s3://$BACKUP_BUCKET/$key" --only-show-errors --sse AES256
remote=$(aws s3 cp "s3://$BACKUP_BUCKET/$key" - --only-show-errors | sha256sum | cut -d' ' -f1)
[[ "$remote" == "$checksum" ]] || { echo "Checksum mismatch" >&2; exit 1; }
echo "Verified encrypted upload: $key SHA256=$checksum"
