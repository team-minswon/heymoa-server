#!/usr/bin/env bash
# api ↔ realtime 의 양방향 컴파일 차단을 확인한다(qa.md Q5b). 한쪽에 임시 클래스를 두고 다른 쪽이 일부러 import 하면
# `compileKotlin` 이 실패하고 오류가 위반 파일을 가리켜야 하며, 되돌린 뒤에는 통과해야 한다.
# 사용: JAVA_HOME=... docs/issues/APP-1000-empty-modules-and-slice/compile-block.sh   (저장소 루트에서)
set -u
cd "$(dirname "$0")/../../.."
PKG=com/heymoa/modulecheck
cleanup() { rm -rf api/src/main/kotlin/$PKG realtime/src/main/kotlin/$PKG; }
trap cleanup EXIT
G="./gradlew --no-daemon --console=plain -q"
status=0

put() { # <모듈> <파일> <내용>
  mkdir -p "$1/src/main/kotlin/$PKG"
  printf 'package com.heymoa.modulecheck\n\n%s\n' "$3" > "$1/src/main/kotlin/$PKG/$2"
}

check() { # <import 하는 쪽> <import 당하는 쪽> <클래스>
  cleanup
  put "$2" "${3}.kt" "class ${3}"
  put "$1" "Importer.kt" "class Importer { val x = ${3}() }"
  out=$($G ":$1:compileKotlin" 2>&1)
  if [ $? -ne 0 ] && echo "$out" | grep -q "$1/src/main/kotlin/$PKG/Importer.kt"; then
    echo "차단 확인: $1 → $2  ($(echo "$out" | grep -m1 'Importer.kt' | sed 's#.*/\(Importer.kt\)#\1#'))"
  else
    echo "실패: $1 → $2 가 컴파일을 막지 못했다"; echo "$out" | tail -5; status=1
  fi
}

check api realtime RealtimeOnly
check realtime api ApiOnly

cleanup
$G :api:compileKotlin :realtime:compileKotlin >/dev/null 2>&1 && echo "되돌린 뒤 통과" || { echo "실패: 되돌린 뒤에도 컴파일이 깨졌다"; status=1; }
exit $status
