#!/bin/sh
set -eu

# Hardened MySQL Backup Script (.sql.gz + .sha256 + rotation + --dry-run)
# Never prints MYSQL_PASSWORD to stdout/stderr or process arguments (uses MYSQL_PWD).

DRY_RUN=0
for arg in "$@"; do
  case "$arg" in
    --dry-run) DRY_RUN=1 ;;
    *) echo "[backup] Unknown argument: $arg" >&2; exit 2 ;;
  esac
done

BACKUP_DIR="${BACKUP_DIR:-/backups}"
MYSQL_HOST="${MYSQL_HOST:-mysql}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_DATABASE="${MYSQL_DATABASE:-vlance_copilot}"
MYSQL_USER="${MYSQL_USER:-vlance}"
KEEP_COUNT="${BACKUP_KEEP_COUNT:-${BACKUP_KEEP_DAYS:-7}}"

if [ -z "${MYSQL_PASSWORD:-}" ] && [ -z "${MYSQL_PWD:-}" ] && [ "$DRY_RUN" -eq 0 ]; then
  echo "[backup] ERROR: MYSQL_PASSWORD or MYSQL_PWD must be set" >&2
  exit 1
fi

export MYSQL_PWD="${MYSQL_PWD:-${MYSQL_PASSWORD:-}}"
mkdir -p "$BACKUP_DIR"

TIMESTAMP="$(date +%Y%m%d_%H%M%S)"
OUT_FILE="${BACKUP_DIR}/${MYSQL_DATABASE}_${TIMESTAMP}.sql.gz"
SHA_FILE="${OUT_FILE}.sha256"

if [ "$DRY_RUN" -eq 1 ]; then
  echo "[backup][DRY-RUN] Would dump db='${MYSQL_DATABASE}' host='${MYSQL_HOST}:${MYSQL_PORT}' user='${MYSQL_USER}' -> '${OUT_FILE}'"
  echo "[backup][DRY-RUN] Would write SHA-256 checksum -> '${SHA_FILE}'"
  echo "[backup][DRY-RUN] Would retain latest ${KEEP_COUNT} backups in '${BACKUP_DIR}'"
  exit 0
fi

echo "[backup] Starting mysqldump for '${MYSQL_DATABASE}' -> '${OUT_FILE}'"
mysqldump \
  --host="$MYSQL_HOST" \
  --port="$MYSQL_PORT" \
  --user="$MYSQL_USER" \
  --no-tablespaces \
  --single-transaction \
  --quick \
  --routines \
  --triggers \
  "$MYSQL_DATABASE" | gzip > "$OUT_FILE"

(cd "$BACKUP_DIR" && sha256sum "$(basename "$OUT_FILE")" > "$(basename "$SHA_FILE")")
echo "[backup] Checksum written: ${SHA_FILE}"

echo "[backup] Pruning old backups (keeping latest ${KEEP_COUNT})..."
ls -1t "${BACKUP_DIR}/${MYSQL_DATABASE}_"*.sql.gz 2>/dev/null | tail -n +"$((KEEP_COUNT + 1))" | while IFS= read -r old_file; do
  rm -f "$old_file" "${old_file}.sha256"
done

echo "[backup] Completed successfully."
