#!/usr/bin/env bash
# dev·main으로의 직접 push를 막습니다.
#
# GitHub 브랜치 보호가 더 싼 해법이지만 이 레포는 private 무료 플랜이라 못 씁니다
# (`gh api repos/:owner/:repo/branches/dev/protection` → 403 "Upgrade to GitHub Pro").
# CI는 push된 뒤에 돌아 이미 늦습니다. 그래서 hook이 유일한 도구입니다.
#
# 실측 근거: 2026-07-30 기준 최근 5커밋 중 3개(APP-282·APP-288·f2e117b)가 PR 없이
# dev에 들어갔고, 그중 APP-288은 공개 계약 변경 + Flyway 마이그레이션이었습니다.
set -euo pipefail

command=$(python3 -c 'import json,sys; print(json.load(sys.stdin).get("tool_input",{}).get("command",""))' 2>/dev/null || true)

case "$command" in
  *"git push"*) ;;
  *) exit 0 ;;
esac

branch=$(git symbolic-ref --short HEAD 2>/dev/null || echo "")

# 현재 브랜치가 보호 대상이거나, refspec이 보호 브랜치를 명시적으로 밀 때 막습니다.
# 단어 경계를 봅니다 — feature/dev-tools 나 app-1-main-flow 를 오탐하지 않게.
blocked=""
case "$branch" in
  dev|main) blocked="$branch" ;;
esac
if printf '%s' "$command" | grep -Eq '(^|[[:space:]:])(dev|main)([[:space:]]|$)'; then
  blocked="${blocked:-dev·main}"
fi

[ -z "$blocked" ] && exit 0

cat >&2 <<EOF
$blocked 브랜치로의 직접 push를 막았습니다.

이 레포는 PR로 병합합니다 (CLAUDE.md "커밋과 PR", skill pr-flow).
직접 push하면 codex 리뷰 회차·PR 템플릿·사람의 눈이 전부 빠지는데,
dev push도 CI를 돌리므로 초록불이 떠서 아무 신호가 없습니다.

feature/app-N-slug 브랜치에서 PR을 올리세요.
EOF
exit 2
