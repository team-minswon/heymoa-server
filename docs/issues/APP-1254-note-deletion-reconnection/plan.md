# 회의 삭제 후 관계 격리와 재연결 적용 순서

- 이슈: [APP-1254](https://linear.app/minswon/issue/APP-1254)
- spec: docs `origin/docs/app-1254/note-deletion-reconnection:projects/PRO-48-명제·관계-온톨로지와-AI-workflow-품질-고도화/spec/APP-1254/spec.md` @ `bf072b24082951a3011ad0ba9aa1269cc6ce947c`
- 프로젝트 브랜치: 없음
- APP 브랜치: `feature/app-1254-note-deletion-reconnection` ← `origin/dev`
- 병합: 선행 APP-1251의 검증된 커밋을 반영하고 APP-1255 공동 재현 후 dev 대상 PR로 병합합니다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 확인 | 결과 |
|---|---|---|
| 계약 | NOTE_DELETED와 기존 callback 조립 조회 | 별도 식별자 이벤트와 내부 경로를 더합니다. 기존 캐시 봉투와 혼합하지 않습니다. |
| 실측 | AI 실험 report 및 기반 삭제 시험 | 계약 검사와 모델 품질 시험을 구분했습니다. 운영 처리량 수치는 가정하지 않습니다. |
| 경계 | EndedMeetingQueryDao·ReadMeetingAnalysisFlowHandler·ProjectKnowledgeQueryDao | 과거 성공 fallback과 승인 관계·요약의 모든 조회에서 격리를 적용해야 합니다. |
| 되돌리기 | 물리 삭제·작업 상태 | 삭제 내용은 백업 외 복원이 불가능합니다. 미완료 작업은 격리한 채 재시도합니다. |
| 사용자 결정 | 보존 정책과 AI 담당 합의 | 승계 결정·할 일 보존, 불확실 관계 격리, 유한 후보 범위, 전체 판정 원자 적용으로 확정했습니다. |

## 건드리는 것

| 경로 | 현재 | 변경 |
|---|---|---|
| `core/.../note/application` | 삭제 트랜잭션과 정리 포트 | 작업 스냅샷·격리·결과 검증 조율, claim-check·결과 유스케이스 |
| `persistence/.../note/infra/persistence` | 회의 저장소 | 작업·세대·근거 참조 저장과 정확한 잠금·멱등 적용 |
| `core/.../analysis/application` | 성공 callback fallback | 삭제 세대 이전 영향 결과 격리와 늦은 callback 차단 |
| `persistence/.../project/infra/persistence` | 승인 지식 관계 조회 | 격리 관계 제외와 검증한 유지·삭제·추가 관계 적용 |
| `api/.../note/presentation/api` | 회의 공개 API | 내부 인증 claim-check·결과 경로 및 문서화 |
| `core/.../outbox`·`api/.../sqs` | 식별자 이벤트 전달 | 별도 재연결 이벤트 전송과 재시도 |

## 순서

### 1. 선행 삭제 반영과 격리 저장

APP-1251을 반영합니다. 원본 requestId·정확한 끝점과 revision·발화 evidence·알려진 근거 의존 참조를 수집합니다. 삭제 트랜잭션에 작업·세대·격리·outbox를 기록합니다. provenance가 없으면 완전하다고 추정하지 않습니다. 대기·실패와 과거 성공 fallback에서 격리를 유지합니다.

- 검증: 실제 DB에서 삭제·격리·롤백·지연 callback을 확인합니다.
- 되돌리기: 새 소비자를 중지하고 격리를 유지합니다. 삭제 원본은 복원하지 않습니다.

### 2. 버전 고정 입력과 결과 원자 적용

현재 생존 입력과 승계 항목으로 유한 candidateScopes를 발급합니다. inputVersion은 삭제 세대·원본 requestId·입력 전체를 정규화해 해시합니다. 프로젝트→회의→요청 순서로 잠그고 결과 적용 시 다시 읽습니다. 오래된 결과는 409와 새 작업을 발급합니다. assessments·fingerprint·REMOVE 집합·coverage·근거 범위를 검증하고 COMPLETED만 원자 적용합니다. UNKNOWN/PARTIAL은 이력만 남기며 재시도합니다.

- 검증: 누락·중복·가짜 참조·잘못된 지문·부분 SUPERSEDES·순환 의존·동시 변경·중복 결과 시험을 실행합니다.
- 되돌리기: 적용 전에는 작업 취소와 격리 유지로 멈출 수 있습니다. 적용 후에도 원본 회의는 복구되지 않습니다.

### 3. 제품 전송·문서·공동 재현

내부 인증 경로와 식별자만 담는 큐 이벤트를 연결합니다. APP-1255와 삭제→격리→claim-check→판정→callback→조회 및 409 재처리를 재현합니다. REST 계약을 clean 생성하고 docs 미러와 소비자 대조를 마칩니다.

- 검증: `./gradlew clean openapi3`, 양쪽 실제 HTTP 공동 재현 및 마지막 관문.
- 되돌리기: 이벤트 발행을 멈추고 미완료 작업을 격리 상태로 둡니다.

## 마지막 관문

제품 경로 공동 재현 후 `./gradlew spotlessCheck build`를 실행합니다. CI는 로컬 시험을 대체하지 않습니다.

## 안 하는 것

별도 프로젝트 자동 탐색, 의미 간선의 추이적 합성, 승계 항목 상태의 자동 변경, 새 전역 회의 연결 원장은 추가하지 않습니다.
