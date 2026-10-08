#!/usr/bin/env bash
# 규칙 테스트가 일부러 넣은 위반을 막는지 확인한다(I47 완료 기준의 qa.md Q6). 위반 파일은 끝나면(실패해도) 지운다.
# 사용: JAVA_HOME=... docs/issues/APP-956-final-rules-and-operations-check/rule-violation.sh   (어느 위치에서든)
set -u
cd "$(dirname "$0")/../../.."
PKG=com/heymoa/modulecheck
G="./gradlew --no-daemon --console=plain -q"
status=0
CROSS=com/heymoa/workspace/application/ModuleCheckViolator.kt
cleanup() { rm -rf core/src/main/kotlin/$PKG realtime/src/main/kotlin/$PKG core/src/main/kotlin/$CROSS; }
trap cleanup EXIT

try() { # <설명> <넣을 소스 루트> <import 줄> <기대 규칙 이름> <시험 클래스>
  cleanup
  mkdir -p "$2/src/main/kotlin/$PKG/application"   # 계층 규칙은 application 폴더 안의 파일만 본다
  printf 'package com.heymoa.modulecheck.application\n\n%s\n\nclass Violator\n' "$3" > "$2/src/main/kotlin/$PKG/application/Violator.kt"
  out=$($G :test --tests "$5" 2>&1); rc=$?
  xml=build/test-results/test/TEST-$5.xml     # 실패 메시지(규칙 이름·위반 파일)는 -q 출력이 아니라 결과 XML 에 있다
  if [ $rc -ne 0 ] && grep -q "$4" "$xml" && grep -q 'modulecheck/application/Violator.kt' "$xml"; then
    echo "차단 확인: $1 → 테스트 실패, 규칙 \"$4\" 와 위반 파일(modulecheck/application/Violator.kt)이 결과 XML 에 출력"
  else
    echo "실패: $1 가 규칙 테스트를 실패시키지 못했다 (rc=$rc)"; echo "$out" | tail -8; status=1
  fi
}

try "core application 이 infra 를 import" core 'import com.heymoa.common.infra.http.OutboundOutcome' '공용 계층의 infra import' 'com.heymoa.support.ModuleBoundaryRuleTest'
# 도메인 사이 후방 import: workspace 가 분석을 import 한다(허용 목록 backward-imports.txt 에 없는 새 줄)
cleanup
printf 'package com.heymoa.workspace.application\n\nimport com.heymoa.analysis.application.AddMeetingReviewItemService\n\nclass ModuleCheckViolator\n' > core/src/main/kotlin/$CROSS
out=$($G :test --tests 'com.heymoa.support.BoundaryRuleTest' 2>&1); rc=$?
if [ $rc -ne 0 ] && grep -q 'ModuleCheckViolator' build/test-results/test/TEST-com.heymoa.support.BoundaryRuleTest.xml; then
  echo "차단 확인: workspace 가 analysis 를 import → BoundaryRuleTest 실패, 위반 파일(ModuleCheckViolator.kt)이 결과 XML 에 출력"
else
  echo "실패: 도메인 사이 import 가 BoundaryRuleTest 를 실패시키지 못했다 (rc=$rc)"; echo "$out" | tail -8; status=1
fi

try "realtime 이 분석 패키지를 import" realtime 'import com.heymoa.analysis.application.AddMeetingReviewItemService' 'realtime 금지 의존' 'com.heymoa.support.ModuleBoundaryRuleTest'

cleanup
$G :test --tests 'com.heymoa.support.ModuleBoundaryRuleTest' --tests 'com.heymoa.support.BoundaryRuleTest' >/dev/null 2>&1 && echo "되돌린 뒤 규칙 테스트 통과" || { echo "실패: 되돌린 뒤에도 규칙 테스트가 깨졌다"; status=1; }
exit $status
