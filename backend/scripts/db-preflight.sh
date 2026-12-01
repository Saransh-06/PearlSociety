#!/usr/bin/env bash
# ==============================================================================
# Pearl Society — Safe Database & Cloud Preflight Check
# ==============================================================================
# Verifies required env vars are set in the current shell without ever
# printing passwords, usernames, hosts, or JDBC URLs.
# Distinguishes: missing settings, connection/allowlist failure, auth failure,
# TLS verification failure, missing database, and failed Flyway migrations.
# ==============================================================================
set -euo pipefail

PROFILE="${SPRING_PROFILES_ACTIVE:-local}"
MISSING=0

check_required() {
  local name="$1"
  local val="${!name:-}"
  if [[ -z "$val" ]]; then
    echo "[MISSING] $name is unset or empty"
    MISSING=1
  else
    echo "[OK]      $name is set (length=${#val})"
  fi
}

check_optional() {
  local name="$1"
  local val="${!name:-}"
  if [[ -z "$val" ]]; then
    echo "[WARN]    $name is unset (optional for DB/Flyway; feature will be inactive)"
  else
    echo "[OK]      $name is set (length=${#val})"
  fi
}

echo "=== Pearl Society Preflight (profile=${PROFILE}) ==="
check_required "DB_HOST"
check_required "DB_USER"
check_required "DB_PASSWORD"

if [[ "$PROFILE" == "cloud" ]]; then
  check_required "JWT_SECRET"
  check_required "OTP_PEPPER"
  STORAGE_PROVIDER="${PROOF_STORAGE_PROVIDER:-gcs}"
  if [[ "$STORAGE_PROVIDER" == "gcs" ]]; then
    check_required "GCS_BUCKET"
  else
    echo "[INFO]    PROOF_STORAGE_PROVIDER=${STORAGE_PROVIDER} (local storage override)"
  fi
  check_optional "SMTP_USERNAME"
  check_optional "SMTP_PASSWORD"
  check_optional "SMTP_FROM"
  check_optional "GEMINI_API_KEY"
fi

DB_PORT_VAL="${DB_PORT:-$([[ "$PROFILE" == "cloud" ]] && echo 4000 || echo 3306)}"
DB_NAME_VAL="${DB_NAME:-pearl_society}"
echo "[INFO]    DB_PORT=${DB_PORT_VAL}, DB_NAME=${DB_NAME_VAL}"

if [[ "$MISSING" -ne 0 ]]; then
  echo ""
  echo "[FAIL]    Missing required environment variable(s). Export them in this same terminal session."
  exit 1
fi

if ! command -v mysql >/dev/null 2>&1; then
  echo "[WARN]    'mysql' CLI not found; skipping live connection and Flyway status check."
  exit 0
fi

SSL_FLAG="--ssl-mode=DISABLED"
if [[ "$PROFILE" == "cloud" ]]; then
  SSL_FLAG="--ssl-mode=VERIFY_IDENTITY"
fi

echo "[INFO]    Testing MySQL/TiDB connection (${SSL_FLAG})..."
ERR_FILE="$(mktemp)"
trap 'rm -f "$ERR_FILE"' EXIT

if ! MYSQL_PWD="$DB_PASSWORD" mysql \
    -h "$DB_HOST" \
    -P "$DB_PORT_VAL" \
    -u "$DB_USER" \
    "$SSL_FLAG" \
    --connect-timeout=10 \
    -D "$DB_NAME_VAL" \
    -e "SELECT 1;" >/dev/null 2>"$ERR_FILE"; then
  ERR_MSG="$(tr '\n' ' ' < "$ERR_FILE" 2>/dev/null || true)"
  if echo "$ERR_MSG" | grep -qiE "SSL|TLS|certificate|handshake|verify"; then
    echo "[FAIL]    TLS / hostname verification failure (${SSL_FLAG}). Check DB_HOST matches TiDB Connect."
    exit 3
  elif echo "$ERR_MSG" | grep -qiE "Access denied|prefix"; then
    echo "[FAIL]    Authentication failure. Check prefixed DB_USER in TiDB Connect and re-enter DB_PASSWORD with 'read -rs'."
    exit 2
  elif echo "$ERR_MSG" | grep -qiE "Unknown database"; then
    echo "[FAIL]    Database '${DB_NAME_VAL}' does not exist on target server."
    exit 5
  else
    echo "[FAIL]    Connection failure (check network, DB_PORT=${DB_PORT_VAL}, and TiDB IP allowlist)."
    exit 4
  fi
fi

echo "[OK]      Database connection and schema '${DB_NAME_VAL}' access succeeded."

FAILED_COUNT="$(MYSQL_PWD="$DB_PASSWORD" mysql \
    -h "$DB_HOST" -P "$DB_PORT_VAL" -u "$DB_USER" "$SSL_FLAG" \
    -N -B -D "$DB_NAME_VAL" \
    -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = DATABASE() AND table_name = 'flyway_schema_history';" 2>/dev/null || echo "0")"

if [[ "$FAILED_COUNT" == "1" ]]; then
  BAD_MIGRATIONS="$(MYSQL_PWD="$DB_PASSWORD" mysql \
      -h "$DB_HOST" -P "$DB_PORT_VAL" -u "$DB_USER" "$SSL_FLAG" \
      -N -B -D "$DB_NAME_VAL" \
      -e "SELECT COUNT(*) FROM flyway_schema_history WHERE success = 0;" 2>/dev/null || echo "0")"
  if [[ "$BAD_MIGRATIONS" != "0" ]]; then
    echo "[FAIL]    Flyway history has ${BAD_MIGRATIONS} failed migration(s) (success = 0). Inspect flyway_schema_history before repairing."
    exit 6
  fi
  echo "[OK]      Flyway history has no failed migrations."
else
  echo "[INFO]    flyway_schema_history does not exist yet (fresh database)."
fi
