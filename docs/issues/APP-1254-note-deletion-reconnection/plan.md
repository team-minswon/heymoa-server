# 삭제 영향 회의의 링크전용 재계산 구현 순서

- 이슈: [APP-1254](https://linear.app/minswon/issue/APP-1254)
- spec: docs origin/docs/app-1254/note-deletion-reconnection:projects/PRO-48-명제·관계-온톨로지와-AI-workflow-품질-고도화/spec/APP-1254/spec.md @ e8da93bb026a7eae758f902beb88d689fb5b8826
- 프로젝트 브랜치: 없음
- APP 브랜치: feature/app-1254-note-deletion-reconnection ← origin/dev
- 병합: APP-1251의 검증된 커밋을 반영하고 AI APP-1255와 공동 재현한 뒤 dev 대상 PR로 병합합니다.
- 검증: ./gradlew spotlessCheck build

## spec 검토 결과

| 관점 | 확인 | 결과 |
|---|---|---|
| 계약 | 기존 분석 요청/RELATIONS/본문 GET/callback | reconnectLinksOnly 선택 필드와 요청 행의 모드만 추가합니다. 새 큐·API·operation은 없습니다. |
| 실측 | 기존 링크 생성과 조회 코드 | SUMMARY가 안건 연결을 우선하고 일반 RELATIONS는 프로젝트 제안을 포함하므로 조회를 구분해야 합니다. |
| 경계 | Capture·Receive·ProjectMeetingLinks·ReadMeetingAgendaLinks | 링크전용은 회의·안건 연결만 교체하고 일반 결과의 프로젝트 제안과 APPROVED 도착 연결을 보존합니다. |
| 되돌리기 | 삭제 원본과 local outbox | 실패가 삭제를 막지 않도록 재계산은 삭제 뒤 dispatcher에서 수행합니다. 원본 복구에는 백업이 필요합니다. |
| 사용자 결정 | 영향 회의와 시간 순서 | 현재 입력과 확정 안건만 쓰고 시간은 후보 순서로 한정합니다. 승계 항목·요약·검토본은 변경하지 않습니다. |

## 건드리는 것

- core analysis: 요청 모드, 링크전용 capture, 기존 callback 검증과 검토 반영 제외, 일반 제안 조회 구분.
- persistence analysis: 모드 열, 직접 참조로 영향 source ID 수집 및 로컬 outbox, callback 투영의 모드·시각.
- api analysis: 기존 payload factory의 선택 필드.
- core project: 링크전용 회의 연결과 이전 일반 APPROVED 연결 병합.
- core analysis ReadMeetingAgendaLinksHandler: 성공한 최신 링크전용 결과의 agendaLinks를 이전 SUMMARY보다 우선.
- 기존 테스트와 실제 DB 시험: 일반 결과 보존·오류·멱등 재배달·source 추가 삭제.

## 순서

### 1. 모드 저장과 삭제 계기

기본 false인 reconnectLinksOnly를 저장합니다. 영향 source별 로컬 outbox 의도를 기록하고 dispatcher가 현재 입력으로 기존 분석 요청/outbox를 만듭니다. 동일 requestId 재배달은 중복 생성하지 않고 source 삭제는 종료합니다.

- 검증: capture DTO/JSON·DB/outbox·롤백 시험.
- 되돌리기: local dispatcher와 새 발행을 중지합니다.

### 2. 링크전용 결과와 일반 결과의 조회 분리

신규 안건 ref·프로젝트 변경 결과를 거절하고 링크전용 결과로 검토본을 만들거나 수정하지 않습니다. 기존 일반 결과의 프로젝트 제안·APPROVED 도착 연결을 유지합니다. 성공한 최신 링크전용 안건 연결은 이전 SUMMARY보다 우선하며 실패 시 무효 과거 연결로 되돌리지 않습니다.

- 검증: callback·일반 제안 보존·회의/안건 연결·실패 fallback 시험.
- 되돌리기: 새 발행을 중지하고 삭제 무효 표식은 유지합니다.

### 3. AI 공동 재현과 계약 반영

APP-1255와 실제 요청/응답을 대조합니다. 입력에서 삭제 회의가 빠지고 요약·승계 항목이 유지되는지 확인합니다. 기존 REST 계약을 clean 생성하고 docs·web 미러와 코드 생성을 갱신합니다.

- 검증: ./gradlew clean openapi3 및 양쪽 실제 HTTP 공동 재현.
- 되돌리기: AI 선택 필드 수용을 먼저 배포하고 Server 발행을 나중에 배포합니다.

## 마지막 관문

제품 공동 재현 뒤 ./gradlew spotlessCheck build를 실행합니다. CI는 로컬 검증을 대체하지 않습니다.

## 안 하는 것

새 operation·전체 assessments·새 큐·claim-check API·전역 재판정·별도 프로젝트 탐색·승계 항목 변경·원문 재요약은 추가하지 않습니다.
