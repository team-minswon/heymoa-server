#!/usr/bin/env bash
# 문의 답변 등록(APP-1398). 운영자 계정(operator.emails, APP-1615)의 로그인 쿠키로 부른다. 처음 등록하면 사용자에게 알리고,
# 이미 답한 문의를 고칠 때는 --renotify 를 줄 때만 다시 알린다.
#
#   HEYMOA_ACCESS_TOKEN=<access_token 쿠키 값> scripts/answer-feedback.sh <feedbackId> <답변 파일|-> [--renotify]
#
# 답변은 파일(또는 - 로 표준 입력)에서 읽어 줄바꿈을 그대로 보낸다. HEYMOA_API 로 서버를 바꾼다(기본 운영).
set -euo pipefail

usage() { echo "사용법: HEYMOA_ACCESS_TOKEN=... $0 <feedbackId> <답변 파일|-> [--renotify]" >&2; exit 2; }
[[ $# -ge 2 && $# -le 3 ]] || usage
feedback_id=$1
answer_file=$2
renotify=false
if [[ $# -eq 3 ]]; then [[ $3 == --renotify ]] || usage; renotify=true; fi
: "${HEYMOA_ACCESS_TOKEN:?access_token 쿠키 값을 HEYMOA_ACCESS_TOKEN 에 넣어 주세요}"
api=${HEYMOA_API:-https://api.heymoa.app}

if [[ $answer_file == - ]]; then answer=$(cat); else answer=$(cat -- "$answer_file"); fi
body=$(jq -n --arg answer "$answer" --argjson renotify "$renotify" '{answer: $answer, renotify: $renotify}')

# 토큰을 명령줄 인자에 싣지 않게 쿠키는 표준 입력의 설정으로 넘긴다(ps 에 안 보인다)
curl -sS --fail-with-body -X PUT "$api/v1/admin/feedbacks/$feedback_id/answer" \
  -H 'Content-Type: application/json' --data-binary "$body" \
  -K - <<<"cookie = \"access_token=$HEYMOA_ACCESS_TOKEN\""
echo
