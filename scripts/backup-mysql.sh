#!/bin/sh
set -eu

BACKUP_DIR="${BACKUP_DIR:-/backups}"
MYSQL_HOST="${MYSQL_HOST:-mysql}"
MYSQL_DATABASE="${MYSQL_DATABASE:-vlance_copilot}"
MYSQL_USER="${MYSQL_USER:-vlance}"
MYSQL_PASSWORD="${MYSQL_PASSWORD:-}"
KEEP_COUNT="${BACKUP_KEEP_DAYS:-7}"

mkdir -p "$BACKUP_DIR"

TIMESTAMP="$(date +%Y%m%d_%H%M%S)"
OUT_FILE="${BACKUP_DIR}/${MYSQL_DATABASE}_${TIMESTAMP}.sql.gz"

echo "[backup] Starting mysqldump for ${MYSQL_DATABASE} -> ${OUT_FILE}"
mysqldump \
  --host="$MYSQL_HOST" \
  --user="$MYSQL_USER" \
  --password="$MYSQL_PASSWORD" \
  --single-transaction \
  --quick \
  --routines \
  --triggers \
  "$MYSQL_DATABASE" | gzip > "$OUT_FILE"

echo "[backup] Completed ${OUT_FILE}. Pruning old backups (keeping latest ${KEEP_COUNT})..."
ls -1t "${BACKUP_DIR}/${MYSQL_DATABASE}_"*.sql.gz 2>/dev/null | tail -n +"$((KEEP_COUNT + 1))" | xargs -r rm -f
echo "[backup] Done."
