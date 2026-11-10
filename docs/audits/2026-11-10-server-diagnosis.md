# heymoa-server 진단 (2026-11-10)

`chore/index-cleanup`(40d7aa015) 기준으로 코드 전체와 운영 데이터를 함께 본 결과입니다. 고친 것은 같은 브랜치(`chore/server-improve`)의 커밋으로 남겼고, 여기에는 **무엇이 문제이고 근거가 무엇인지**와 **남긴 것**을 적습니다.

## 근거로 쓴 것

| 출처 | 기간·방법 | 본 것 |
|---|---|---|
| Grafana Loki | 14일, `service_name="heymoa-server"` | WARN·ERROR 줄을 문구별로 묶음 |
| Grafana Prometheus | 7~14일 | 경로별 요청 수·소요·상태 코드, Hikari 풀, 아웃박스 지연 |
| CloudWatch RDS 로그 | 14일 | 500ms 넘는 쿼리, 잠금 대기, 교착, DB 오류 |
| 운영 RDS (읽기 전용 ECS 일회성 태스크) | 누적 통계(`stats_reset` 없음) | `pg_stat_user_tables`·`pg_stat_user_indexes`, 인덱스 없는 FK |
| 코드 | main 1,867 파일·9만 줄, 마이그레이션 137개 | 보안·동시성·쿼리·죽은 코드·로그·테스트 |

`pg_stat_statements` 는 설치돼 있지 않아 쿼리별 누적 시간은 못 봤습니다.

## 운영 상태 요약

**지금 터지고 있는 장애는 없습니다.** 문제는 조건이 맞으면 터지는 잠복 결함과, 읽기 어렵게 쌓인 구조·문서 쪽입니다.

- 14일간 5xx 응답 0건, 교착 0건, 잠금 대기 3건, Hikari 최대 3/10(대기 0), 아웃박스 격리 행 0
- 7일 WARN·ERROR 약 60줄. 가장 많은 것은 배포 창의 `아웃박스 발행 건너뜀 … reason=no_dispatcher`(한 시간에 76줄, 옛 인스턴스가 새 이벤트를 모르는 설계된 경로)
- 500ms 넘는 쿼리는 전부 ai DB(`heymoa_ai`)이거나 사람이 돌린 덤프·조회. server 테이블의 느린 쿼리는 없음
- 요청의 60%가 ai 의 폴링 `GET /internal/v1/notes/transcript-cursors`(7일 103만 회, 평균 5ms)
- 느린 경로: `POST /v1/webhooks/pyannote` p95 6.8초, `GET /v1/projects/{id}/meeting-links` p95 0.96초, `POST /v1/agent-chats/{id}/messages` p95 0.77초
- 표는 작습니다(notes 319행, sessions 403행, 가장 큰 `transcript_segments` 18만 행·250MB). 인덱스 문제는 지금 비용이 아니라 **행이 늘 때의 기울기**입니다

## 영역별 문제

상태: ✅ 고침(커밋) · 🟡 승인·결정 필요 · ⬜ 못 함

### 1. 장애 처리·동시성

| # | 문제 | 근거 | 상태 |
|---|---|---|---|
| 1-1 | 전사 워치독이 버려진 세션 전부를 한 트랜잭션에서 닫아, 한 세션에서 예외가 나면 전부 롤백되고 매 판 같은 실패가 반복됨. 멀쩡한 버려진 회의까지 영영 진행 중으로 남음 | `CloseStaleTranscriptionSessionsService`. 운영 7일 「버려진 전사 세션 종료 완료」 15회 — 실제 도는 경로 | ✅ 세션별 트랜잭션, 제약 위반은 그 행만 건너뜀 |
| 1-2 | `@Scheduled` 밖으로 샌 예외를 Spring 기본 처리기가 매 판 ERROR+스택으로 남김. 작업 이름이 줄에 없고, 1초 주기 워치독은 DB 장애 조치 동안 초당 한 줄 | 세 스케줄러 풀에 `errorHandler` 없음. `OutboxPublishScheduler`·`FailStaleAgentChatTurnsService`·삭제 감시 등이 잡지 않고 던짐 | ✅ `ScheduledTaskErrorHandler` |
| 1-3 | 노트 토픽 Valkey `PUBLISH` 가 전사 갈래 잠금 안에서 동기(명령 시한 2초). Valkey 가 느리면 같은 갈래의 오디오 전송까지 멈춤 | `SonioxBranch` → `UtteranceWriter` → `NoteTopicEventListener` → `NoteTopicRelay.publish` | 🟡 PR #288 로 고쳤다가 보류한 건. 재개 조건(로그에 Valkey 시간 초과)은 14일간 0건이라 아직 안 맞음 |
| 1-4 | 런타임 DB 연결에 `lock_timeout`·`statement_timeout` 이 없음. 잠금을 오래 쥔 트랜잭션 하나가 풀(10)을 말릴 수 있음 | `application.yml` Hikari 설정. 마이그레이션에만 `SET LOCAL` | 🟡 값 결정 필요 |
| 1-5 | 중지 회의 메일 소비자가 노트 `FOR UPDATE` 를 쥔 채 SES 를 호출(최대 10초) | `SendPausedMeetingMailService`. KDoc 에 의도로 적혀 있음 | 🟡 의도된 설계. 3단계(의도 기록 → 발송 → 결과 기록)로 나누는 것을 권장 |
| 1-6 | 아웃박스 발행 트랜잭션 안에서 S3 목록·삭제와 노트 삭제가 돎. 발행 poller 가 스레드 하나라 긴 정리 한 건이 다른 행을 막음 | `RecordingPurgeDispatcher`·`NoteAudioPurgeDispatcher`·`WorkspaceDeletionDispatchers` | ⬜ 구조 변경이 큼 |
| 1-7 | 노트 토픽 수신 실행기 큐가 무제한(`newSingleThreadExecutor`), 발행 실패 뒤 재시도 없음 | `NoteTopicRelay` | 🟡 1-3 과 같은 결정에 묶임 |
| 1-8 | 삭제 재개 감시가 잠금 없이 `NOT EXISTS` 뒤 INSERT 해 인스턴스 둘이 같은 걸음을 중복으로 넣을 수 있음(결과는 멱등) | `WatchWorkspaceDeletionsService`·`WatchUserDeletionsService` | ⬜ 영향 작음 |

### 2. 보안

IDOR·인증 우회 같은 높음 등급은 찾지 못했습니다(`/internal/**` 상수 시간 비교, 서비스마다 멤버십 확인, STOMP 구독 재검증, OAuth PKCE·state 확인).

| # | 문제 | 근거 | 상태 |
|---|---|---|---|
| 2-1 | 공개 경로 `/v1/webhooks/pyannote` 가 서명을 보기 전에 본문 전체를 `String` 으로 읽음. 요청 크기 상한이 어디에도 없음 | `PyannoteWebhookController` | ✅ 8MB 까지만 읽고 413 |
| 2-2 | 같은 웹훅의 거절 로그가 인증 전 헤더 원문을 실음 | 같은 파일 | ✅ |
| 2-3 | refresh 토큰이 회전하지 않고 절대 수명이 없음. 30일 안에 한 번씩 쓰면 무기한 | `RefreshTokensService`·`Session.extend`. APP-624 의 의도된 설계 | 🟡 절대 수명 도입 여부 결정 필요 |
| 2-4 | 공유 메일로 사용자당 시간당 300개 외부 주소에 PDF·자유 문구 발송 가능 | `NoteShareMail`(10명 × 30회) | 🟡 정책 결정(하루 수신자 상한 등) |
| 2-5 | Google `email_verified` 를 확인하지 않고 이메일 클레임으로 초대 수락·운영자 판정 | `OAuth2AuthenticationSuccessHandler` | 🟡 로그인 경로라 확인 후 적용 권장 |
| 2-6 | 접근 토큰 검증이 `token_type`·`iss` 를 안 봄(지금은 같은 키로 서명하는 다른 토큰이 없어 악용 불가) | `JwtConfig` | ⬜ 낮음 |
| 2-7 | 쿠키 도메인 `.heymoa.app` + CSRF 검사 없음 | prod `application.yml` | 🟡 하위 도메인 운영 현황에 달림 |
| 2-8 | 데스크톱 로그인·OAuth 클라이언트 등록의 전역 한도를 소수 IP 로 소진 가능 | `DesktopAuthProperties`·`AgentOAuthProperties` | 🟡 한도 값 결정 |

### 3. DB 쿼리·인덱스

| # | 문제 | 운영 근거 | 상태 |
|---|---|---|---|
| 3-1 | 채팅 턴 워치독(1초 주기)이 `status in (?, ?)` 바인드라 부분 인덱스를 못 탐 | `agent_chat_turns` 순차 스캔 344만 회·읽은 행 14억 | ✅ 리터럴 조건 |
| 3-2 | 분석 요청 만료 스윕의 조건(`settled_at is null`)과 부분 인덱스 조건(`callback_body is null`)이 어긋남 | `meeting_analysis_requests` 순차 스캔 10.5만 회, `project_analysis_requests` 9.9만 회 | 🟡 마이그레이션 필요(아래 DDL) |
| 3-3 | 인덱스 없는 FK 18개. 프로젝트 삭제 때 `meeting_approvals.project_id`(CASCADE)와 그 승인을 가리키는 FK 3개가 순차 스캔 | `pg_constraint` 조회 | 🟡 마이그레이션 필요 |
| 3-4 | `workspace_members` 에 `user_id` 선두 인덱스 없음(내 워크스페이스 목록) | 유니크가 `(workspace_id, user_id)` | 🟡 마이그레이션 필요 |
| 3-5 | 한 번도 안 쓰인 인덱스: `idx_diarization_jobs_submitted`, `idx_notes_paused`, `uk_audio_objects_s3_key`(13.9MB), `uk_users_email`(조회는 `lower(email)`) 등 | `idx_scan = 0` | 🟡 유니크는 제약이라 유지, 일반 인덱스 둘은 삭제 후보 |
| 3-6 | 회의 목록 정렬 키가 식(`coalesce(meeting_started_at, 첫 세션 시각, created_at)`)이라 인덱스를 못 쓰고 `limit` 이 선택값 | `notes` 순차 스캔 1,070만 회(319행이라 지금은 쌈) | 🟡 열 백필 + 인덱스(마이그레이션) |
| 3-7 | 화자 분리 웹훅이 `provider_job_id` 로 두 번 조회하는데 인덱스 없음 | `diarization_jobs` 순차 스캔 61.7만 회(대부분 조립 poller) | 🟡 마이그레이션 필요 |
| 3-8 | 무제한 목록: 대화 메시지 전체, 워크스페이스 노트 전체(ai 내부 호출), 분석 콜백 본문 이력 전체 | 코드 | ⬜ 계약 변경이 따름 |

권장 DDL(모두 `CREATE INDEX CONCURRENTLY`, 파일 하나에 인덱스 하나):

```sql
-- 3-2
CREATE INDEX CONCURRENTLY idx_meeting_analysis_requests_unsettled ON meeting_analysis_requests (created_at)
  WHERE kind = 'ANALYSIS' AND settled_at IS NULL AND rejected_at IS NULL AND expired_at IS NULL;
DROP INDEX CONCURRENTLY idx_meeting_analysis_requests_expiry;
-- 3-3
CREATE INDEX CONCURRENTLY idx_meeting_approvals_project_version ON meeting_approvals (project_id, approval_version);
CREATE INDEX CONCURRENTLY idx_meeting_reviews_approval ON meeting_reviews (approval_id);
CREATE INDEX CONCURRENTLY idx_project_task_revisions_approval ON project_task_revisions (approval_id) WHERE approval_id IS NOT NULL;
CREATE INDEX CONCURRENTLY idx_meeting_review_items_ended_by ON meeting_review_items (ended_by_approval_id) WHERE ended_by_approval_id IS NOT NULL;
-- 3-4
CREATE INDEX CONCURRENTLY idx_workspace_members_user_created ON workspace_members (user_id, created_at, id);
-- 3-7 (유니크가 맞는지 업무 규칙 확인)
CREATE INDEX CONCURRENTLY idx_diarization_jobs_provider_job ON diarization_jobs (provider_job_id) WHERE provider_job_id IS NOT NULL;
```

지금까지의 마이그레이션은 모두 `CONCURRENTLY` 없이 `lock_timeout` 만 걸고 인덱스를 만들었습니다. 표가 커지면 rule `data-migration` 에 「큰 표의 인덱스는 CONCURRENTLY, 파일 하나에 하나」를 더하는 것을 권합니다.

### 4. 로그·관측

보간 로그·`e.message` 전달·companion 로거·4xx 스택은 0건이었습니다.

| # | 문제 | 근거 | 상태 |
|---|---|---|---|
| 4-1 | 스케줄러가 노트 하나를 처리하는 구간에 `noteId` MDC 가 없어 외부 호출·SQL 실패 줄이 노트 타임라인에서 빠짐 | 워치독·오디오 정산·자동 종료·만료 스윕 | ✅ `withLogContext` |
| 4-2 | 실시간 가상 스레드(Soniox 갈래·오디오 적재·핸드오버) 대부분이 MDC 없이 돎 | `realtime` 에서 `withLogContext` 는 한 곳뿐 | ⬜ noteId 를 생성자로 넘겨야 해 범위가 큼 |
| 4-3 | Valkey 가 죽으면 인증 요청마다 WARN 한 줄 + 최대 2초 지연. 폴백 분기를 보는 테스트도 없었음 | `ValkeyUserAccessRevocation` | ✅ 실패 뒤 10초는 DB 로 바로 판정 |
| 4-4 | 화자 분리에 지표가 없음(적체·webhook 유실은 로그뿐) | `diarization` 에 `MeterRegistry` 사용 0건 | ⬜ |
| 4-5 | prod 문서의 `management.metrics.enable` 접두사 차단을 보는 테스트가 없음(APP-405 에서 지표 15개를 열흘 죽인 자리) | `ApplicationYamlTest` | ⬜ |
| 4-6 | Micrometer 가 Spring Security 필터 체인·스케줄 작업 관측을 지표로 내보내 계열 수를 씀(스케줄 계열만 168개) | Prometheus 계열 수 | 🟡 Grafana 무료 한도(1만 계열)와 함께 볼 것 |

### 5. 죽은 코드·중복·구조

클래스 단위의 죽은 코드는 거의 없습니다(예외·이벤트·yml 키 모두 짝이 맞음, `@Disabled` 0건).

| # | 문제 | 근거 | 상태 |
|---|---|---|---|
| 5-1 | 메일 본문을 그리는 코드는 `api` 인데 템플릿은 조립 모듈 리소스에 있고, 그 때문에 api 대상 단위 테스트가 루트에 남아 있었음. 같은 이름의 테스트 클래스가 두 모듈에 갈려 있었음 | `src/main/resources/templates`, 루트 `src/test` 의 Spring 없는 테스트 78건 중 api 대상 39건 | ✅ 템플릿과 테스트 37개를 api 로 |
| 5-2 | 프로젝트 요약 생성 경로가 멈춘 채 남음(APP-925). 요청 쪽(`RequestProjectSummaryHandler` 등 4파일)은 main 호출자가 0, 콜백·디스패처·큐·만료 스윕은 그 요청이 없으면 영영 안 돎 | KDoc 「이 코드는 server ② 에서 지웁니다」, main 참조 0 | 🟡 ai 의 큐 소비·콜백, docs 계약, 표 삭제 마이그레이션이 함께 움직여야 함 |
| 5-3 | 레거시 분석 표(`analysis_jobs`·`meeting_items`) 읽기 경로와 4개 핸들러의 `legacy` 분기 | 쓰기 메서드·저장소 3개는 main 참조 0 | 🟡 옛 행 보존 정책 결정 |
| 5-4 | 꺼진 플래그 `agent-chat.turn-watchdog.heartbeat-enabled`(taskdef 에 없음)의 분기 | `FailStaleAgentChatTurnsService` | 🟡 켤 계획인지 결정 |
| 5-5 | 회의 결과 메일·공유 메일 소비자가 같은 골격 두 벌, 한 줄짜리 아웃박스 위임기 10여 개, `isCitationsDistinct()` 9벌 | `NoteResultMailConsumer`·`NoteShareMailConsumer` 등 | ⬜ |
| 5-6 | 책임이 섞인 큰 파일: `TranscriptionStreamHandler`(889줄: 부착·수신·리스·드레인), `ProjectKnowledgeQueryDaoImpl`(806줄), `GlobalExceptionHandler`(758줄: 매핑 표 + 핸들러 + 레벨 정책) | `wc -l` | ⬜ |
| 5-7 | 조립 모듈 `build.gradle.kts` 가 하위 모듈이 이미 선언한 의존 30여 줄을 다시 선언 | 루트 main 은 Spring 코어만 import | ⬜ 런타임 클래스패스 대조가 필요 |
| 5-8 | 루트에 남은 core·infra·realtime 대상 단위 테스트 12건, 대상 불분명 32건 | 같은 측정 | ⬜ |
| 5-9 | 일회성 운영 스크립트 2개(`scripts/purge-legacy-recordings.py`·`republish-orphan-chat-deletions.py`) | 「한 번 지운다」 | 🟡 실행이 끝났으면 삭제 |

### 6. 문서·안내 체계

| # | 문제 | 근거 | 상태 |
|---|---|---|---|
| 6-1 | 매 세션 자동 로드되는 규칙이 112KB(약 3.5만 토큰). `architecture.md` 45KB 의 절반 이상이 「어느 이슈에서 무엇을 옮겼나」 이력 | `wc -c harness/rules/*` | 「모듈 의존 방향」 문단만 ✅, 나머지는 아래 권장안 |
| 6-2 | `docs/` 에 과거 계획 215개 파일(3.3MB). `docs/superpowers/plans` 48건 중 26건이 지금 없는 경로를 가리킴 | 경로 존재 확인 | 🟡 보존 방침 결정 |
| 6-3 | rule `issue-tracking` 의 「번호 없이 코드를 건드리지 않는다」는 이번 작업처럼 여러 문제를 묶어 보는 정리와 맞지 않음 | — | 아래 권장안 |

## 규칙에 대한 권장안

1. **`architecture.md` 를 규범과 이력으로 가릅니다.** 「모듈 의존 방향」 문단처럼 APP 번호별 이동 이력을 한 문단에 이어 붙인 서술은 규칙이 아니라 기록입니다. 규칙(표·금지·기준 구현)만 남기고 이력은 docs repo 의 PRO-57 문서로 보내면 절반 이하가 됩니다.
2. **애그리거트별 모델·엔티티 분리 규약**(「조건부 갱신」「자식 컬렉션」「덧붙이기만」「에이전트 대화」「프로젝트」 다섯 절)은 그 애그리거트의 영속 파일 KDoc 이 원본이 되는 편이 낫습니다. 규칙 문서에는 공통 표 하나와 「명시 저장에서 지킬 것 넷」만 두는 것을 권합니다.
3. **`issue-tracking`**: 번호 예외에 「진단·정리 묶음은 커밋 본문에 근거를 적는다」를 더하는 것을 권합니다.
4. **`data-migration`**: 큰 표의 `CREATE INDEX CONCURRENTLY` 와 `NOT VALID → VALIDATE` 를 더합니다.
5. **`docs-layout`**: 끝난 계획 문서의 수명(예: 병합 뒤 docs repo 로 옮기거나 지운다)을 정합니다. 지금은 「작업과 함께 굳는다」만 있어 쌓이기만 합니다.
