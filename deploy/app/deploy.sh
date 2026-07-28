#!/usr/bin/env bash
set -Eeuo pipefail

readonly SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
readonly PROJECT_DIR="$(cd -- "${SCRIPT_DIR}/../.." && pwd)"
readonly COMPOSE_FILE="${SCRIPT_DIR}/compose.yml"
readonly AWS_REGION="${AWS_REGION:-ap-northeast-2}"
readonly APP_SECRET_ID="${APP_SECRET_ID:-heymoa/server/prod}"
readonly DB_SECRET_ID="${DB_SECRET_ID:-rds!db-6e699368-28b6-44df-a65c-203c66dc1d32}"

# export한 앱 설정 키 이름들. cleanup이 무엇을 지워야 하는지 알려면 목록이 필요하다.
app_secret_keys=""

cleanup() {
    local key
    for key in ${app_secret_keys}; do
        unset "${key}"
    done
    unset DB_USERNAME DB_PASSWORD app_secret db_secret app_secret_keys
}
trap cleanup EXIT

for command_name in aws docker jq; do
    if ! command -v "${command_name}" >/dev/null 2>&1; then
        echo "Required command not found: ${command_name}" >&2
        exit 1
    fi
done

fetch_secret() {
    aws secretsmanager get-secret-value \
        --region "${AWS_REGION}" \
        --secret-id "$1" \
        --query SecretString \
        --output text \
        --no-cli-pager
}

# 앱 설정. 예전에는 `.env.prod` 파일이 이 자리였다(APP-260).
app_secret="$(fetch_secret "${APP_SECRET_ID}")"

# 값이 문자열이 아니면 막는다. JSON `null`이 가장 위험하다 — 아래 변환이 `KEY=null`이라는
# **문자열**을 만들고, compose의 `${VAR:?}`는 값이 있다고 보고 통과시킨다. INTERNAL_API_TOKEN이
# 그렇게 되면 서버가 "null"을 공유 시크릿으로 쓰는 상태로 정상 기동한다.
invalid_keys="$(jq -r 'to_entries[] | select(.value | type != "string") | "\(.key)(\(.value | type))"' <<<"${app_secret}")"
if [[ -n "${invalid_keys}" ]]; then
    echo "Secret values must be strings: ${invalid_keys//$'\n'/, }" >&2
    exit 1
fi

# 값에 개행이 있으면 아래 read 루프가 한 줄을 둘로 쪼개 **조용히 잘린 값**을 export한다.
# 잘린 시크릿은 기동에는 성공하고 런타임에만 틀리므로 원인을 찾기 어렵다. 여기서 막는다.
multiline_keys="$(jq -r 'to_entries[] | select(.value | test("\n")) | .key' <<<"${app_secret}")"
if [[ -n "${multiline_keys}" ]]; then
    echo "Secret values must not contain newlines: ${multiline_keys//$'\n'/, }" >&2
    exit 1
fi

app_secret_keys="$(jq -r 'keys[]' <<<"${app_secret}")"
while IFS= read -r entry; do
    export "${entry?}"
done < <(jq -r 'to_entries[] | "\(.key)=\(.value)"' <<<"${app_secret}")

unset app_secret

# RDS 마스터 자격증명은 7일마다 회전한다. 앱 시크릿에 복사해두면 회전 즉시 낡으므로
# 매 배포에 관리형 Secret에서 직접 읽는다.
db_secret="$(fetch_secret "${DB_SECRET_ID}")"

export DB_USERNAME
DB_USERNAME="$(jq -er '.username' <<<"${db_secret}")"

export DB_PASSWORD
DB_PASSWORD="$(jq -er '.password' <<<"${db_secret}")"

unset db_secret

cd "${PROJECT_DIR}"

# `--env-file`이 없다. compose.yml의 `${VAR:?}` 보간은 셸 환경을 그대로 읽는다.
docker compose \
    -f "${COMPOSE_FILE}" \
    up -d --build api-server
