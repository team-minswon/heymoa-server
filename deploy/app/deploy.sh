#!/usr/bin/env bash
set -Eeuo pipefail

readonly SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_DIR="$(cd -- "${SCRIPT_DIR}/../.." && pwd)"
readonly ENV_FILE="${PROJECT_DIR}/.env.prod"
readonly COMPOSE_FILE="${SCRIPT_DIR}/compose.yml"
readonly AWS_REGION="${AWS_REGION:-ap-northeast-2}"
readonly DB_SECRET_ID="${DB_SECRET_ID:-rds!db-6e699368-28b6-44df-a65c-203c66dc1d32}"

cleanup() {
    unset DB_USERNAME DB_PASSWORD db_secret
}
trap cleanup EXIT

for command_name in aws docker jq; do
    if ! command -v "${command_name}" >/dev/null 2>&1; then
        echo "Required command not found: ${command_name}" >&2
        exit 1
    fi
done

if [[ ! -f "${ENV_FILE}" ]]; then
    echo "Environment file not found: ${ENV_FILE}" >&2
    exit 1
fi

db_secret="$(
    aws secretsmanager get-secret-value \
        --region "${AWS_REGION}" \
        --secret-id "${DB_SECRET_ID}" \
        --query SecretString \
        --output text \
        --no-cli-pager
)"

export DB_USERNAME
DB_USERNAME="$(jq -er '.username' <<<"${db_secret}")"

export DB_PASSWORD
DB_PASSWORD="$(jq -er '.password' <<<"${db_secret}")"

unset db_secret

cd "${PROJECT_DIR}"

docker compose \
    --env-file "${ENV_FILE}" \
    -f "${COMPOSE_FILE}" \
    up -d --build api-server
