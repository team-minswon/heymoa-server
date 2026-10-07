#!/usr/bin/env bash
# 조립 모듈(루트) main ↔ realtime 의 양방향 컴파일 차단을 확인한다(I31 완료 기준 1, qa.md Q5a).
#   루트 main 이 realtime 클래스를 import 하면 `:compileKotlin` 이, realtime 이 루트 클래스를 import 하면 `:realtime:compileKotlin` 이
#   위반 파일을 가리키며 실패해야 하고, 되돌린 뒤에는 통과해야 한다.
# 사용: JAVA_HOME=... docs/issues/APP-1001-transcription-runtime-to-realtime-module/compile-block.sh   (어느 위치에서든)
set -u
cd "$(dirname "$0")/../../.."
PKG=com/heymoa/modulecheck
cleanup() { rm -rf src/main/kotlin/$PKG realtime/src/main/kotlin/$PKG; }
trap cleanup EXIT
G="./gradlew --no-daemon --console=plain -q"
status=0

put() { # <소스 루트> <파일> <내용>
  mkdir -p "$1/src/main/kotlin/$PKG"
  printf 'package com.heymoa.modulecheck\n\n%s\n' "$3" > "$1/src/main/kotlin/$PKG/$2"
}

check() { # <import 하는 쪽 소스 루트> <import 당하는 쪽 소스 루트> <클래스> <컴파일 태스크>
  cleanup
  put "$2" "${3}.kt" "class ${3}"
  put "$1" "Importer.kt" "class Importer { val x = ${3}() }"
  out=$($G "$4" 2>&1)
  if [ $? -ne 0 ] && echo "$out" | grep -q "src/main/kotlin/$PKG/Importer.kt"; then
    echo "차단 확인: ${1:-루트} → ${2:-루트}  ($(echo "$out" | grep -m1 'Importer.kt' | sed 's#.*/\(Importer.kt\)#\1#'))"
  else
    echo "실패: ${1:-루트} → ${2:-루트} 가 컴파일을 막지 못했다"; echo "$out" | tail -5; status=1
  fi
}

check "." realtime RealtimeOnly :compileKotlin
check realtime "." AssemblyOnly :realtime:compileKotlin

cleanup
$G :compileKotlin :realtime:compileKotlin >/dev/null 2>&1 && echo "되돌린 뒤 통과" || { echo "실패: 되돌린 뒤에도 컴파일이 깨졌다"; status=1; }
exit $status
