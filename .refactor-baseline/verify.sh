#!/usr/bin/env bash
# refactor/ddd 검증 게이트.
#
# 각 도메인 커밋 전에 돌립니다. 셋 다 통과해야 그 커밋이 "동작을 안 바꿨다"는 증거가 됩니다.
#
#   1. spotlessCheck build  — ktlint + 컴파일 + 테스트 전체 (CI가 멈춰 있어 이것이 유일한 게이트)
#   2. OpenAPI  diff 0      — REST 계약이 리팩터링 전과 같은가
#   3. AsyncAPI diff 0      — WebSocket 계약이 리팩터링 전과 같은가
#
# 2·3이 필요한 이유: 리팩터링은 테스트 코드와 Fixtures도 같이 바꿉니다. 그래서 테스트
# 초록불만으로는 "테스트를 동작에 맞춰 고친 것"과 구분이 안 됩니다. 계약은 외부에서 본
# 동작 그 자체라 이 구분을 해줍니다.
#
# 계약이 의도적으로 바뀌었으면 baseline을 갱신하고 왜 바꿨는지 커밋 메시지에 적습니다.

set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

BASE=".refactor-baseline"
FAIL=0

echo "▶ 1/3  spotlessCheck build"
if ./gradlew spotlessCheck build --console=plain > "$BASE/.build.log" 2>&1; then
  echo "  ✅ 통과"
else
  echo "  ❌ 실패 — 마지막 40줄:"
  tail -40 "$BASE/.build.log" | sed 's/^/     /'
  FAIL=1
fi

echo "▶ 2/3  OpenAPI 계약 (clean openapi3)"
# clean을 빼면 삭제된 경로가 옛 스니펫에서 되살아납니다 (rule: api-contract).
if ./gradlew clean openapi3 --console=plain > "$BASE/.openapi.log" 2>&1; then
  if diff -u "$BASE/openapi3.baseline.yml" build/api-spec/openapi3.yml > "$BASE/.openapi.diff"; then
    echo "  ✅ 계약 불변"
  else
    echo "  ⚠️  계약이 달라졌습니다 ($(grep -c '^[+-]' "$BASE/.openapi.diff") 줄) → $BASE/.openapi.diff"
    FAIL=1
  fi
else
  echo "  ❌ openapi3 생성 실패 → $BASE/.openapi.log"
  FAIL=1
fi

echo "▶ 3/3  AsyncAPI 계약"
if diff -u "$BASE/asyncapi.baseline.yml" asyncapi.yml > "$BASE/.asyncapi.diff"; then
  echo "  ✅ 계약 불변"
else
  echo "  ⚠️  계약이 달라졌습니다 → $BASE/.asyncapi.diff"
  FAIL=1
fi

echo
[ "$FAIL" -eq 0 ] && echo "통과 — 커밋해도 됩니다." || echo "실패 — 위를 보고 고친 뒤 다시 돌리세요."
exit "$FAIL"
