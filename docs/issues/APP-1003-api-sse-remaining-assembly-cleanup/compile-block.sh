#!/usr/bin/env bash
# api ↔ realtime 최종 컴파일 차단과 조립 main → api/realtime 차단을 확인한다(I33 완료 기준, qa.md Q5).
#   한쪽이 다른 쪽 클래스를 import 하면 컴파일이 위반 파일을 가리키며 실패해야 하고, 되돌린 뒤에는 통과해야 한다.
# 사용: JAVA_HOME=... docs/issues/APP-1003-api-sse-remaining-assembly-cleanup/compile-block.sh   (어느 위치에서든)
set -u
cd "$(dirname "$0")/../../.."
PKG=com/heymoa/modulecheck
cleanup() { rm -rf src/main/kotlin/$PKG api/src/main/kotlin/$PKG realtime/src/main/kotlin/$PKG; }
trap cleanup EXIT
G="./gradlew --no-daemon --console=plain -q"
status=0

put() { mkdir -p "$1/src/main/kotlin/$PKG"; printf 'package com.heymoa.modulecheck\n\n%s\n' "$3" > "$1/src/main/kotlin/$PKG/$2"; }

check() { # <import 하는 쪽 소스 루트> <당하는 쪽 소스 루트> <클래스> <컴파일 태스크>
  cleanup
  put "$2" "${3}.kt" "class ${3}"
  put "$1" "Importer.kt" "class Importer { val x = ${3}() }"
  out=$($G "$4" 2>&1)
  if [ $? -ne 0 ] && echo "$out" | grep -q "src/main/kotlin/$PKG/Importer.kt"; then
    echo "차단 확인: $1 → $2  ($(echo "$out" | grep -m1 'Importer.kt' | sed 's#.*/\(Importer.kt\)#\1#'))"
  else
    echo "실패: $1 → $2 가 컴파일을 막지 못했다"; echo "$out" | tail -5; status=1
  fi
}

check api realtime RealtimeOnly :api:compileKotlin
check realtime api ApiOnly :realtime:compileKotlin
check . api ApiOnly :compileKotlin
check . realtime RealtimeOnly :compileKotlin

cleanup
$G :compileKotlin :api:compileKotlin :realtime:compileKotlin >/dev/null 2>&1 && echo "되돌린 뒤 통과" || { echo "실패: 되돌린 뒤에도 컴파일이 깨졌다"; status=1; }
exit $status
