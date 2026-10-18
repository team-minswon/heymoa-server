# 회의 뒤 요약·관계 서버 수용 구현 순서

- 이슈: [APP-1151](https://linear.app/minswon/issue/APP-1151)
- 공통 spec: docs `origin/docs/app-604/final-summary:projects/PRO-48-명제-관계-온톨로지-재정립/spec/APP-604/spec.md` @ `3570618`
- AI 계약: 같은 checkpoint의 `contracts/specs/openapi3-ai.yml`
- APP 브랜치: `feature/app-1151-final-summary` ← `dev` (서버 AGENTS.md·pr-flow 기준)
- 병합: 로컬 검증과 리뷰를 통과한 뒤 dev 대상 PR, squash
- 검증: `./gradlew spotlessCheck build`

## 대조 결과

| 관점 | 확인한 근거와 판단 |
|---|---|
| 계약 | AI 계약의 선택 taskStatus·abstract·conflicts와 SUMMARY agendaLinks를 추가 수용합니다. 옛 요청 배정과 원문 재전송은 보존합니다. |
| 실측 | 성능 개선 수치를 주장하지 않습니다. 실제 업무 상태와 이전 안건 연결은 묶음 조회로 읽습니다. |
| 경계 | 요청 배정·흐름 상태·callback reader·검토 개요·프로젝트 연결 조회·PDF와 메일의 overview 소비를 확인합니다. 분석은 프로젝트 구현을 직접 import하지 않습니다. |
| 되돌리기 | callback 원문 저장 구조를 유지하고 기존 필드를 삭제하지 않습니다. 저장된 새 결과를 읽는 서버를 유지한 채 AI를 되돌릴 수 있습니다. |
| 결정 | APP-604 공통 spec과 사용자 승인 범위를 따릅니다. 관계의 종류·대상은 AI 판정을 보존하고 수신만으로 승인·업무 상태를 바꾸지 않습니다. |

## 순서

1. SUMMARY와 RELATIONS DTO·리더에 새 필드를 추가합니다. abstract를 검토 lead와 overview에 적용하고, 최신 SUMMARY의 헤드라인은 잠근 노트의 빈 제목에만 반영합니다. 기존 reader·요약 단위 검사를 실행합니다.
2. 프로젝트 연결 조립에서 SUMMARY 안건 연결을 별도로 읽고, 같은 회의의 ref를 저장된 안건에 풉니다. 같은 회의·이전 회의·승격 항목의 충돌과 이어짐을 조회하며 잘못된 끝점만 제외합니다. 연결 조립·저장 재조회 검사를 실행합니다.
3. 원본 명제와 실제 업무 연결을 묶음 조회해 현재·이전 입력의 taskStatus를 채우고, 이전 안건에 previous를 전달합니다. 입력 직렬화·소속 경계 검사를 실행합니다.
4. A/B 배정·관계 재시도·수동 재요청과 영역 상태를 맞춥니다. 옛 요청 행은 저장된 requestedRegions로 해석합니다. 중복 이벤트·도착 순서·최신 요청 검사를 실행합니다.
5. 새/옛 callback의 누적·종결 수신부터 저장·검토·연결 조회까지 통합 검증하고 DocsTest를 갱신합니다. `./gradlew spotlessCheck build`와 `./gradlew clean openapi3` 후 생성 계약을 확인하고 docs 미러를 준비합니다.

담당만 실패한 재시도에서는 성공한 관계와 그 제안에 저장된 검토 선택을 보존합니다. 배포 전의 요청 A 가 관계를 이미 성공시켰으면 최초 자동 B 도 담당만 요청합니다. 관계와 담당이 모두 실패한 경우에만 두 영역을 함께 다시 요청합니다.

화자 분리 중이거나 성공했지만 아직 첫 요청 B 가 보관되지 않은 관계 PENDING 도 확정 대기에 포함합니다. 화자 분리 없음·실패의 SKIPPED 는 요약만으로 확정할 수 있고, 확정과 제안 조회·선택 검증은 같은 현재 주기 요청을 사용하며, 현재 요청 A 보다 오래된 관계 callback 을 사용하지 않습니다. 새 주기에서 사라진 END 선택은 500 대신 기존 충돌로 거절하고 저장된 선택을 null 로 해제할 수 있습니다. 검토 응답의 decisions 는 현재 제안에서 사라진 저장 선택도 돌려주므로 새로고침 뒤에도 해제 대상을 읽을 수 있고 APPLIED 이력은 보존합니다.

각 변경은 기존 필드를 유지하므로 서버 변경 커밋을 되돌려 복구할 수 있으나, 새 결과를 수신한 뒤에는 해당 필드를 읽을 수 있는 서버를 유지합니다. 운영 배포와 옛 필드 제거는 이 작업에 포함하지 않습니다.

## 배포 조건

- 새 결과 수용은 항상 동작합니다. 새 입력 전송은 `AnalysisProperties.finalSummaryInputs`로 분리하며 기본은 끕니다. 실제 설정과 환경 변수는 루트 application.yml의 analysis 설정을 따릅니다.
- APP-604 AI 이미지가 새 선택 필드를 수용하는 것을 짝 검사한 뒤 전송을 켭니다. 기존 AI의 strict 입력 스키마는 null인 새 필드도 거절합니다.
- AI rollback 전에는 전송을 끄고, 이미 새 필드를 담아 보관·큐잉한 요청을 새 AI로 처리 완료해야 합니다. 보관된 요청의 입력과 digest를 설정에 따라 다시 쓰지 않습니다.
- 안건 저장은 회의 뒤 SUMMARY의 최종 섹션 순서를 따릅니다. 캡처 뒤 지워져 다시 만든 안건의 ref는 저장된 origin으로 풉니다.
