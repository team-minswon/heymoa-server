# APP-67 — 회의 종료 + 분석 잡 생성 + AI 디스패치 설계

- Linear: [APP-67](https://linear.app/minswon/issue/APP-67)
- 계약: [heymoa-ai.openapi.yml](https://github.com/team-minswon/docs/blob/main/contracts/heymoa-ai.openapi.yml)
- 상위 설계: [3-서비스 아키텍처 스펙](https://github.com/team-minswon/docs/blob/main/superpowers/specs/2026-07-21-heymoa-service-contracts-design.md)
- 저장소: heymoa-server

## 핵심 결정

| 결정 | 내용 |
|---|---|
| 분석 트리거 | 세션 종료가 아니라 **명시적 "회의 종료" 액션**. 세션 종료는 일시 중지일 뿐이며 전사는 재시작 가능 |
| 회의 상태 | `Note.meetingStatus`: `IN_PROGRESS` → `ENDED` (단방향, 되돌리기 없음) |
| 종료 후 규칙 | 새 전사 세션 시작 차단. 분석 재실행은 허용 (실패 복구·재요약 경로) |
| 활성 세션 처리 | 종료 시 ACTIVE 세션 있으면 **409** (웹이 먼저 stop). READY 세션은 조용히 interrupt |
| ID 형식 | 전부 13자 TSID로 통일. 계약의 `format: uuid` 제거 완료 |
| 마이그레이션 | **V3** (한지원 초대 브랜치의 V3와 충돌 시 머지 때 번호 조정) |
| 디스패치 실패 | `PENDING` 유지, 요청은 성공 응답. 복구는 APP-73 워치독 몫 — 이번 범위 아님 |

## 1. 도메인

**Note** (기존 엔티티 확장)
- `meetingStatus` 컬럼 추가 (`VARCHAR(20)`, default `IN_PROGRESS`)
- `endMeeting()`: `IN_PROGRESS`에서만 허용, 아니면 예외

**AnalysisJob** (신규 `com.heymoa.analysis` 모듈 — 기존 domain/application/infra/presentation 구조)
- `id` = analysisId (13자 TSID, `@Tsid`), `noteId`, `status`
- 상태: `PENDING → RUNNING → SUCCEEDED | FAILED` (SUCCEEDED/FAILED 전이는 APP-72)
- `markRunning()`: `PENDING`에서만. AuditableEntity 상속 (워치독의 "RUNNING 경과 시간"은 updatedAt 사용)

**V3 마이그레이션**: `notes.meeting_status` 컬럼 + `analysis_jobs` 테이블 (note_id 인덱스)

## 2. API

**`POST /v1/notes/{noteId}/meeting-end`** — 회의 종료
1. 노트 멤버 검증 (`NoteAccessHandler.requireNoteMember`)
2. ACTIVE 전사 세션 존재 → 409 (`TranscriptionInProgressException`)
3. READY 세션 interrupt (`StartTranscriptionSessionService`의 기존 패턴)
4. `note.endMeeting()` — 이미 ENDED면 409 (`MeetingAlreadyEndedException`)
5. `AnalysisJob` 생성 (`PENDING`)
6. 커밋 후 AI 디스패치 (아래)
- 응답: `analysisId` 포함 (재분석 API와 동일 형태)

**`POST /v1/notes/{noteId}/analyses`** — 재분석
- ENDED 노트만 (아니면 409), PENDING/RUNNING 잡 존재 시 409 (중복 방지)
- 새 잡 생성 + 디스패치. 응답에 `analysisId` 포함

**기존 API 변경**
- `StartTranscriptionSessionService`: ENDED 노트면 409 (`MeetingAlreadyEndedException` 재사용)
- note 조회 응답에 `meetingStatus` 노출 (웹 버튼 상태 판단용)

## 3. AI 디스패치

- **HTTP Interface** (`@HttpExchange`) + `RestClient` 어댑터 — `HeymoaAiApi` 인터페이스를 `HttpServiceProxyFactory`로 생성 (신규 도입, `analysis/infra/ai/`)
- `POST {heymoa.ai.base-url}/internal/v1/analyses`
- payload (계약 `CreateAnalysisRequest`): `analysisId`, `noteId`, `callbackUrl` = `{heymoa.ai.callback-base-url}/internal/v1/callbacks/analyses/{analysisId}`, `segments` = `TranscriptQueryDao.findAllByNoteId` 전체 (`startedAtMs→startMs`, `endedAtMs→endMs` 매핑). `language`/`participants`는 저장 데이터가 없어 생략 (계약상 optional)
- 잡 생성 트랜잭션 **커밋 후** 동기 호출. 202 수신 → 별도 트랜잭션에서 `markRunning()`
- 호출 실패·타임아웃·non-202 → `PENDING` 유지, API 응답은 성공 (워치독이 재디스패치)
- 설정: `heymoa.ai.base-url`, `heymoa.ai.callback-base-url`, 타임아웃

## 4. 테스트

- 단위: `AnalysisJob`·`Note.endMeeting` 상태 전이 (성공/거부)
- IT (회의 종료): 정상 종료 → ENDED + PENDING 잡 생성 / ACTIVE 세션 409 / 재종료 409 / READY 세션 interrupt 확인 / ENDED 노트 전사 시작 409
- IT (재분석): ENDED에서 새 잡 / IN_PROGRESS 409 / 진행 중 잡 존재 409
- 디스패치 (WireMock): 202 → RUNNING 전이 / 연결 실패 → PENDING 유지 + API 성공 / 요청 payload가 계약 스키마 필드와 일치
- DocsTest: 신규 endpoint 2개 (restdocs — openapi3 산출 필수)

## 범위 제외

- callback 수신·결과 영속화 (APP-72), 워치독 (APP-73), 웹 UI (APP-70)
- 회의 종료 취소, 세션 자동 종료 정책
