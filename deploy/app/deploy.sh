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

# 원격보다 뒤처진 코드를 배포하지 않는다.
#
# git pull이 실패해도(자격증명 만료 등) 이 스크립트는 그대로 돌아 **옛 코드를 다시 빌드해
# 재기동**한다. 배포는 성공한 것처럼 보이는데 아무것도 안 바뀌고, 재기동 단절만 남는다.
# 실제로 밟았다(2026-07-26). 그래서 여기서 막는다.
#
# 의도적으로 특정 커밋에 머무를 때는 ALLOW_BEHIND=1로 넘긴다.
if [[ "${ALLOW_BEHIND:-0}" != "1" ]]; then
    branch="$(git -C "${PROJECT_DIR}" rev-parse --abbrev-ref HEAD)"
    if ! git -C "${PROJECT_DIR}" fetch --quiet origin "${branch}"; then
        echo "origin fetch 실패: 원격과 대조할 수 없어 중단한다. 자격증명을 확인하라." >&2
        exit 1
    fi
    behind="$(git -C "${PROJECT_DIR}" rev-list --count "HEAD..origin/${branch}")"
    if [[ "${behind}" != "0" ]]; then
        echo "origin/${branch}보다 ${behind}개 뒤처져 있다. 배포를 중단한다." >&2
        echo "  git pull --ff-only origin ${branch}  를 먼저 실행하라." >&2
        echo "  의도한 것이면 ALLOW_BEHIND=1 로 다시 실행하라." >&2
        exit 1
    fi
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
