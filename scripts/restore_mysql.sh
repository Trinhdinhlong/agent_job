#!/bin/sh
set -eu

# Safe MySQL Restore Script with SHA-256 verification, isolated target DB drill, and mandatory --confirm.
# Never prints MYSQL_PASSWORD to logs or process arguments (uses MYSQL_PWD).

BACKUP_FILE=""
TARGET_DB=""
CONFIRMED=0
DRY_RUN=0

while [ $# -gt 0 ]; do
  case "$1" in
    --target-db)
      TARGET_DB="${2:-}"
      shift 2
      ;;
    --confirm)
      CONFIRMED=1
      shift
      ;;
    --dry-run)
      DRY_RUN=1
      shift
      ;;
    -*)
      echo "[restore] Unknown flag: $1" >&2
      exit 2
      ;;
    *)
      BACKUP_FILE="$1"
      shift
      ;;
  esac
done

if [ -z "$BACKUP_FILE" ]; then
  echo "Usage: restore_mysql.sh <backup.sql.gz> [--target-db <drill_db>] [--confirm] [--dry-run]" >&2
  exit 2
fi

if [ ! -f "$BACKUP_FILE" ]; then
  echo "[restore] ERROR: Backup file not found: $BACKUP_FILE" >&2
  exit 1
fi

SHA_FILE="${BACKUP_FILE}.sha256"
if [ ! -f "$SHA_FILE" ]; then
  echo "[restore] ERROR: Missing checksum file: $SHA_FILE" >&2
  exit 1
fi

BACKUP_DIR="$(dirname "$BACKUP_FILE")"
SHA_BASE="$(basename "$SHA_FILE")"
echo "[restore] Verifying SHA-256 checksum (${SHA_FILE})..."
(cd "$BACKUP_DIR" && sha256sum -c "$SHA_BASE")

MYSQL_HOST="${MYSQL_HOST:-mysql}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_USER="${MYSQL_USER:-vlance}"
TARGET_DB="${TARGET_DB:-${MYSQL_DATABASE:-vlance_copilot}_restore_drill}"

if [ "$DRY_RUN" -eq 1 ]; then
  echo "[restore][DRY-RUN] Checksum OK. Would restore '${BACKUP_FILE}' into target DB '${TARGET_DB}' on '${MYSQL_HOST}:${MYSQL_PORT}'."
  exit 0
fi

if [ "$CONFIRMED" -ne 1 ]; then
  echo "[restore] ABORTED: Pass --confirm to execute restore into '${TARGET_DB}' (or --dry-run to verify only)." >&2
  exit 3
fi

if [ -z "${MYSQL_PASSWORD:-}" ] && [ -z "${MYSQL_PWD:-}" ]; then
  echo "[restore] ERROR: MYSQL_PASSWORD or MYSQL_PWD must be set" >&2
  exit 1
fi

export MYSQL_PWD="${MYSQL_PWD:-${MYSQL_PASSWORD:-}}"

echo "[restore] Creating target database '${TARGET_DB}' if not exists..."
mysql --host="$MYSQL_HOST" --port="$MYSQL_PORT" --user="$MYSQL_USER" \
  -e "CREATE DATABASE IF NOT EXISTS \`${TARGET_DB}\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

echo "[restore] Importing '${BACKUP_FILE}' into '${TARGET_DB}'..."
gunzip -c "$BACKUP_FILE" | mysql --host="$MYSQL_HOST" --port="$MYSQL_PORT" --user="$MYSQL_USER" "$TARGET_DB"
echo "[restore] Restore into '${TARGET_DB}' completed successfully."
