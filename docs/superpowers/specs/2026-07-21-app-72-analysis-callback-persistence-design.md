# APP-72 — 분석 callback 수신 + 결과 영속화 + 알림 설계

- Linear: [APP-72](https://linear.app/minswon/issue/APP-72)
- 계약: [heymoa-ai.openapi.yml](https://github.com/team-minswon/docs/blob/main/contracts/heymoa-ai.openapi.yml)
- 선행: [APP-67 설계](2026-07-21-app-67-meeting-end-analysis-design.md) (회의 종료 → 잡 생성 → AI 디스패치, 완료)
- 상위 설계: [3-서비스 아키텍처 스펙](https://github.com/team-minswon/docs/blob/main/superpowers/specs/2026-07-21-heymoa-service-contracts-design.md)
- 저장소: heymoa-server (+ docs repo 계약 수정)

## 0. 이 이슈가 구현하는 것 (한 줄)

APP-67의 **반대 방향 완결편**: heymoa-ai가 분석을 끝내고 결과를 서버로 POST할 때, 그걸 받아서 DB에 저장하고 잡을 `SUCCEEDED`/`FAILED`로 전이시키며, 프론트가 완료를 확인할 수 있게 한다. 현재는 수신 endpoint가 없어 잡이 영원히 `RUNNING`에 머문다.

## 핵심 결정 (브레인스토밍에서 확정)

| 결정 | 내용 | 이유 |
|---|---|---|
| 결과 저장 형태 | `overview`/`actionItems`/`insights` 셋 다 **markdown 문자열**. `analysis_jobs`에 컬럼만 추가, 자식 테이블 없음 | 분석 결과는 재생성 가능한 파생 데이터. APP-70이 렌더 전용이라 구조 불필요. 나중에 action item 추적이 실제 기능이 되면 재분석으로 재생성하며 정규화 가능(백필할 원본 데이터 없음) |
| 계약 단순화 | `AnalysisSucceededCallback`의 `actionItems`/`insights`를 오브젝트 배열 → markdown string으로 변경 | heymoa-ai(A2) 아직 구현 전이라 지금 바꾸면 재작업 0. AI가 구조를 만들어 보냈다가 서버가 뭉개는 낭비 제거 |
| 완료 알림 방식 | **폴링** — STOMP/SSE 없음. 프론트가 GET latest endpoint를 조회 | 1회성 완료 신호엔 STOMP는 과함. 폴링은 새 인프라 0 + 멀티 인스턴스 안전(아무 인스턴스나 DB에서 응답). 상위 스펙의 STOMP 원안에서 의도적으로 이탈 |
| /internal 격리 | 경로 프리픽스 `/internal/**` + `permitAll` | 서비스 간 인증은 상위 스펙 스코프 아웃. 프로덕션은 ingress에서 `/internal/**` 외부 차단(서버가 유일한 public edge) |
| 상태 전이 멱등 | 종료 상태(SUCCEEDED/FAILED)면 no-op. 비종료(PENDING·RUNNING)에서만 전이 | 중복 callback 무시(계약 요구). 디스패치 때 `markRunning` 실패로 PENDING인 채 callback 올 수 있어 PENDING에서도 수용 |

## 1. 계약 변경 (docs repo가 원본)

`docs/contracts/heymoa-ai.openapi.yml`:

- `AnalysisSucceededCallback`:
  - `overview`: `type: string` (markdown) — 변경 없음
  - `actionItems`: 오브젝트 배열 → **`type: string`** (markdown, 예: 담당자 포함한 체크리스트)
  - `insights`: 오브젝트 배열 → **`type: string`** (markdown)
- `AnalysisFailedCallback` (`error.code`, `error.message`): 변경 없음
- heymoa-server 빌드 산출 openapi 미러(`heymoa-server.openapi.yml`)에 callback endpoint가 DocsTest로 자동 포함되도록 반영

## 2. 도메인 · 영속화

**V5 마이그레이션** (`V5__add_analysis_result_columns.sql`) — `analysis_jobs` ALTER, 전부 nullable:

```sql
ALTER TABLE analysis_jobs
  ADD COLUMN overview      TEXT,
  ADD COLUMN action_items  TEXT,
  ADD COLUMN insights      TEXT,
  ADD COLUMN error_code    VARCHAR(50),
  ADD COLUMN error_message TEXT;
```

**`AnalysisJob`** (도메인 메서드 추가):

- `markSucceeded(overview: String, actionItems: String, insights: String)`
  - 이미 종료 상태면 no-op(멱등). 아니면 결과 3필드 세팅 + `status = SUCCEEDED`
- `markFailed(code: String, message: String)`
  - 이미 종료 상태면 no-op. 아니면 `error_code`/`error_message` 세팅 + `status = FAILED`
- 두 메서드 모두 PENDING·RUNNING에서 전이 허용 (종료 상태에서만 no-op)
- 결과/에러 컬럼은 nullable `var`, `protected set`

**리포지토리** (`AnalysisJobRepository` / JPA):

- `findByIdForUpdate(id): AnalysisJob?` — callback 처리 시 행 잠금(동시 중복 callback 직렬화)
- `findLatestByNoteId(noteId): AnalysisJob?` — 읽기 endpoint용 (`findTopByNoteIdOrderByCreatedAtDesc`)

## 3. Callback 수신 API

**`POST /internal/v1/callbacks/analyses/{analysisId}`** → **204 No Content**

- 인증 없음(내부 호출). `permitAll`
- 요청 본문: `status` discriminator로 SUCCEEDED/FAILED 역직렬화 (Jackson `@JsonTypeInfo`/`@JsonSubTypes` 또는 수동 매핑)
- 처리 (`PersistAnalysisResultService`, `@Transactional`):
  1. `findByIdForUpdate(analysisId)` — 없으면 404 (`AnalysisJobNotFoundException`) + warn 로그
  2. 이미 종료 상태면 no-op (멱등) → 204
  3. SUCCEEDED → `markSucceeded(...)`, FAILED → `markFailed(...)`
- 응답 바디 없음(204)

**엣지 케이스**

- 미존재 analysisId → 404 (AI 설정 오류 신호). 완료된 잡 중복 callback → 204 무시
- 커밋 실패 시 AI가 재발송(계약: 완료 잡은 callback 재발송 멱등)

## 4. 보안

`SecurityConfig.securityFilterChain`의 `authorizeHttpRequests`에 추가 (`anyRequest, authenticated` **앞에**):

```kotlin
authorize("/internal/**", permitAll)
```

- 프로덕션 하드닝(스펙 노트, 이번 범위 아님): ingress에서 `/internal/**` 외부 라우팅 차단 필수. 후속으로 공유 시크릿 헤더 검토

## 5. 완료 알림 = 폴링 + 읽기 endpoint

STOMP/SSE 없음. 프론트는 회의 종료 후 아래를 폴링해 상태가 종료될 때까지 조회하고, 종료되면 결과 렌더.

**`GET /v1/notes/{noteId}/analyses/latest`** — 최신 분석 잡 1건

- 접근 제어: `NoteAccessHandler.requireNoteMember` (읽기)
- `findLatestByNoteId` → 없으면 404 (`AnalysisJobNotFoundException` — 아직 분석 이력 없음)
- 응답: `analysisId`, `status`, `overview?`, `actionItems?`, `insights?`, `errorCode?`, `errorMessage?`
  - PENDING/RUNNING이면 결과 필드 null → 프론트는 "분석 중" 렌더 + 폴링 지속
  - SUCCEEDED면 markdown 3필드, FAILED면 error 필드

> STOMP 원안 대비: 브로커 신설·커밋 후 발행·asyncapi 채널 추가가 전부 사라짐. 즉시성이 실측 요구가 되면 후속 이슈에서 SSE로 승격.

## 6. 테스트

- **단위** (`AnalysisJob`): `markSucceeded`/`markFailed` — PENDING→종료, RUNNING→종료, 종료 상태에서 no-op(멱등)
- **IT (callback 수신)**:
  - SUCCEEDED callback → 컬럼 영속화 + status SUCCEEDED + 204
  - FAILED callback → error 컬럼 + status FAILED + 204
  - 중복 callback(이미 종료) → 무시 + 204, 결과 불변
  - 미존재 analysisId → 404
  - `/internal/**` 무인증 통과(인증 필터 미적용) 확인
- **IT (읽기 endpoint)**: PENDING 잡 조회(결과 null) / SUCCEEDED 조회(markdown) / 분석 이력 없음 404 / 타 워크스페이스 멤버 접근 거부
- **DocsTest**: callback endpoint + GET latest endpoint restdocs → openapi3 산출 + 계약 미러 갱신

## 범위 제외

- 워치독(타임아웃·재디스패치) — APP-73
- 웹 UI 렌더 — APP-70
- 즉시 push 알림(SSE/STOMP) — 필요 입증 시 후속
- action item 정규화(추적·assignee 구조) — 실제 기능화 시 재분석으로 재생성하며 도입
- 서비스 간 인증(mTLS/시크릿 헤더)
