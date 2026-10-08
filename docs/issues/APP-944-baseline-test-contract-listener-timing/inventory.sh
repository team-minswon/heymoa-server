#!/usr/bin/env bash
# 컨텍스트 인벤토리. 기동한 컨텍스트를 통합 테스트(ContextInventoryIT)가 build/baseline/inventory.txt 로 쓴다.
#   inventory.sh gen [출력파일]      테스트를 돌려 인벤토리를 만들고 출력파일(기본 baseline/inventory.txt)에 복사한다
#   inventory.sh compare [기준파일]  테스트를 돌려 새로 만든 인벤토리를 기준과 맞댄다. 같으면 0, 다르면 줄을 출력하고 1
# 새 컨텍스트를 만들지 않는다 -- AbstractIntegrationTest 의 한 벌을 쓴다. Docker 가 떠 있어야 한다(Testcontainers).
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${ROOT:-$(cd "$HERE/../../.." && pwd)}"
GEN="$ROOT/build/baseline/inventory.txt"

run() {
  rm -f "$GEN"
  (cd "$ROOT" && ./gradlew --no-daemon --console=plain :cleanTest :test --tests 'com.heymoa.config.ContextInventoryIT') >&2
  [ -s "$GEN" ] || { echo "인벤토리가 만들어지지 않았습니다: $GEN" >&2; exit 2; }
  grep -q '^## scheduled ([1-9]' "$GEN" || { echo "스케줄 작업 목록이 비어 있습니다 -- 입력이 빠진 것입니다" >&2; exit 2; }
}

case "${1:-}" in
  gen) out="${2:-$HERE/baseline/inventory.txt}"; run; cp "$GEN" "$out"; echo "작성: $out ($(wc -l < "$out") 줄)" ;;
  compare)
    base="${2:-$HERE/baseline/inventory.txt}"
    [ -s "$base" ] || { echo "기준 파일이 없거나 비었습니다: $base" >&2; exit 2; }
    run
    if diff -u "$base" "$GEN"; then echo "컨텍스트 인벤토리: 차이 없음"
    else echo "컨텍스트 인벤토리: 차이 있음 (- 기준에만 있음 = 빠진 것, + 현재에만 있음)" >&2; exit 1; fi ;;
  *) echo "사용: $0 gen [출력파일] | compare [기준파일]" >&2; exit 2 ;;
esac
