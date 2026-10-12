# APP-925 노트 안건 정본과 회의 간 연결 — server ① 구현 순서

- 이슈: [APP-925](https://linear.app/minswon/issue/APP-925)
- spec: APP-925 전용 spec 은 없습니다. 10-12 server·ai·web 세션 합의와 사용자 확정에 따라 계약 원본은 ai spec 두 개입니다.
  - docs `docs/app-1054/live-agenda-settle:projects/PRO-36-프로젝트-맥락-연결/spec/APP-1054/spec.md` @ `be1a1ba`
  - docs `docs/app-827/cross-meeting-links:projects/PRO-36-프로젝트-맥락-연결/spec/APP-827/spec.md` @ `cf91fd5`
- 프로젝트 브랜치: `pro-36/프로젝트-맥락-연결` ← `dev`
- APP 브랜치: `feat/app-925/agendas-and-meeting-links` ← `pro-36/프로젝트-맥락-연결`
- 병합: APP → PRO 는 squash, PRO → `dev` 는 rebase. server ① 은 ai 배포보다 먼저 `dev` 에 들어가야 하므로, ① 이 끝나면 PRO → `dev` 를 ai 쪽과 맞춰 합칩니다
- 검증: `./gradlew spotlessCheck build`

## 무엇을 바꾸나

지금 노트의 안건은 세 벌입니다. 사람이 회의 전에 적는 사전 안건(`note_agendas`), 실시간 분석이 만드는 `AGENDA` 명제와 그 소속(BELONGS_TO), 회의 뒤 요약의 sections 입니다. 이것을 **노트당 안건 행 하나**로 합칩니다. 회의 전에는 웹이, 회의 중에는 ai 확정 일꾼이, 회의 뒤에는 분석 callback 이 그 행을 통째로 교체합니다. 웹 화면, 검토 요약, 다음 회의의 입력(`priorNotes`), 프로젝트의 회의 간 연결 조회가 모두 그 행을 읽습니다.

회의 간 연결은 별도 테이블 없이 callback 원문에 실린 채 저장되고, 조회 때 모읍니다.

배포는 server ① → ai → web → server ② 입니다. 이 plan 은 **server ①(더하기와 채우기)** 만 다룹니다. ① 은 옛 ai, 옛 웹과 함께 돌아도 깨지지 않아야 합니다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 셋이 어긋나 ① 에서 둘 다 받게 합니다. ⑴ callback 리더는 모르는 필드를 거절합니다(`core/.../shared/infra/ai/HeymoaAiJson.kt:42`). 그래서 SUMMARY sections 의 옛 모양(`agenda`·`members`·`ordinal`)과 새 모양(`agendaId`/`ref`·`proposalIds`·`completed`)을 한 DTO 에서 받습니다. ⑵ `GET /v1/notes/{id}/agendas` 는 지금 사전 안건 목록입니다(`NoteAgendaController`). 웹 제품 화면은 쓰지 않고 MSW 목만 씁니다(web 세션 확인). 그래서 ① 에서 새 모양으로 바꿉니다. ⑶ 검토 요약 응답은 옛 필드(`topics`·`agendaItemId`) 옆에 새 필드(`agendas`·`agendaId`)를 함께 싣습니다. 옛 웹이 `summary.topics` 를 그대로 부르기 때문입니다(web `review-graph.tsx:57`) |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 서버 쪽 숫자는 없습니다. 확정 주기(2~3분)와 회의당 쓰기 수는 ai 실험값입니다. 서버 부하는 노트당 GET·PUT 한 쌍으로, 기존 `relation-events` 덧붙이기(노트 잠금)보다 작습니다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 노트 토픽 메시지를 더하면 `NoteTopicEventCoverageTest`·`NoteTopicMessageWireFixtureTest`(`realtime/src/test/resources/note-topic/messages.jsonl`)·루트 `asyncapi.yml` 이 함께 바뀝니다. 컨트롤러 의존은 `AbstractWebTest` 목에 더합니다. 노출 enum 이 생기면 `ExposedEnumContractTest` 에 더합니다. 범위 검사는 `ReceiveMeetingAnalysisCallbackService:48-58` 한 곳입니다. 개념 요약 생성 계기는 `RequestProjectSummaryOnKnowledgeChanged` 하나입니다. 옛 에이전트 안건 도구(`InternalNoteAgentController`)와 `inputs.agendas` 는 옛 ai 가 쓰므로 ① 에서는 남깁니다 |
| 되돌리기 | 복구 비용은 얼마인가 | ① 은 테이블을 더하고 행을 채우기만 합니다. 기존 데이터를 지우거나 덮지 않으므로 코드 revert 로 되돌아갑니다. 새 테이블은 남아도 아무도 읽지 않습니다. 옛 데이터 이관은 같은 원천에서 다시 만들 수 있습니다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 안건 제목 검색 색인은 ai 가 자기 DB 에 임베딩을 두기로 해서 서버 일이 아닙니다(09 세션, 10-12). 되돌림 문턱과 확정 품질은 ai 몫입니다. `priorNotes` 노트 수 N 은 서버 설정값으로 기본 30, 명제는 철회를 뺀 현재 판 전부, 근거 줄은 명제당 3 으로 합의했습니다 |

## 서버 안에서 정하는 것

- **테이블**: 새 테이블을 만들지 않고 사전 안건 테이블 `note_agendas` 를 정본으로 키웁니다(`completed`·`planned`·`ordinal`·출처 `source_request_id`/`source_ref` 열, 소속 `note_agenda_members`, 문장 `note_agenda_sentences`·`note_agenda_sentence_proposals`). 기존 사전 안건 행은 그대로 `planned` 안건이 됩니다. 확정 기준점은 `notes.agenda_as_of_sequence` 입니다. 소속·문장은 JPA 컬렉션(`@OrderColumn`, `SUBSELECT`)으로 매핑하고 JSON 덩어리를 두지 않습니다.
- **모델**: core `note/domain/Agenda` 와 순수 함수 `AgendaSettlement.settle` 입니다. 직전 목록과 보낸 안건으로 새 목록 또는 깨진 규칙 목록을 돌려줍니다(ref 해석·`planned` 이어받기·순서 고정·명제당 한 안건·이 노트의 명제). 같은 요청의 ref 는 안건 행의 출처 열로 풉니다. 옛 사전 안건 CRUD 와 에이전트 도구는 ② 까지 같은 행을 쓰되 작성자가 있는 행만 읽습니다.
- **`asOfSequence` 의 자리**: PUT 본문 최상위, callback 에서는 SUMMARY 결과 최상위입니다(headline·decisions·sections 와 같은 층). 안건마다 두지 않습니다. 확정 하나의 기준점이기 때문입니다(ff 확인).
- **옛 데이터 이관**: 사전 안건은 이미 같은 테이블이라 옮길 것이 없습니다. 남은 원천(옛 노트의 SUMMARY sections, 열린 `AGENDA` 명제와 BELONGS_TO)은 기동 뒤 한 번 도는 Kotlin 러너가 확정 기준점이 비어 있는 노트만 `AgendaSettlement` 로 채웁니다. agendaId 는 엔티티의 TSID 생성기가 매기므로 SQL 로 하지 않습니다. ② 에서 지웁니다.

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `persistence/src/main/resources/db/migration/V{시각}__note_agendas_as_canonical.sql` | (신규) | `note_agendas` 열 추가, 소속·문장 표, `notes.agenda_as_of_sequence` |
| `core/.../note/domain/Agenda.kt`·`AgendaSettlement.kt` | (신규) | 안건 모델과 확정 순수 함수 |
| `core/.../note/application/AgendaRepository.kt`·`ReplaceNoteAgendasHandler.kt`·`PutNoteAgendasService.kt`·`GetNoteAgendasService.kt` | `GetNoteAgendasService` 는 사전 안건 목록 | 새 행을 읽고 쓰는 유스케이스. 옛 서비스 이름은 `GetPlannedNoteAgendasService` 로 옮겨 에이전트 도구가 ② 까지 씁니다 |
| `core/.../shared/application/event/NoteAgendasChangedEvent.kt` | (신규) | 커밋 뒤 노트 토픽으로 내보낼 이벤트 |
| `persistence/.../note/infra/persistence/NoteAgendaEntity.kt`·`NoteAgendaSentenceEntity.kt`·`AgendaRepositoryImpl.kt` | 사전 안건 매핑 | 정본 열·컬렉션 매핑, 목록 통째 교체 |
| `api/.../note/presentation/api/NoteAgendaController.kt`·`dto/*` | 사전 안건 CRUD 4개 | `GET·PUT /v1/notes/{id}/agendas` 새 모양. 개별 CRUD 는 지웁니다(웹 미사용) |
| `api/.../note/presentation/api/InternalNoteAgendaController.kt` | (신규) | `GET·PUT /internal/v1/notes/{id}/agendas` |
| `realtime/.../note/presentation/ws/NoteTopicEventListener.kt`·`dto/NoteTopicMessage.kt`, `asyncapi.yml`, `note-topic/messages.jsonl` | 노트 토픽 메시지들 | `NOTE_AGENDAS_CHANGED(noteId)` 추가 |
| `api/.../analysis/presentation/api/dto/MeetingAgendaSummaryResultRequest.kt`, `core/.../dto/MeetingAgendaSummaryResult.kt` | 옛 sections 모양만 | 새·옛 모양 둘 다 받기, `asOfSequence` |
| `core/.../analysis/application/ReceiveMeetingAnalysisCallbackService.kt` | 범위 검사가 결과 전체를 봄 | 새 sections 로 안건 행 교체(같은 트랜잭션), 새 연결 목록은 범위 검사에서 빼고 source 만 기존 규칙 |
| `core/.../analysis/application/MeetingReviewSummaryFactory.kt`, `dto/MeetingReviewSummary.kt`, `api/.../dto/MeetingReviewSummaryResponse.kt` | `topics`·`agendaItemId` | `agendas`·`agendaId` 를 옆에 더함. 안건은 행에서 읽음 |
| `core/.../analysis/application/BackfillNoteAgendasRunner.kt` | (신규) | 옛 데이터 이관(② 에서 삭제) |
| `api/.../analysis/infra/ai/MeetingAnalysisPayloadFactory.kt`, `persistence/.../MeetingAnalysisSourceQueryDaoImpl.kt`, `core/.../shared/infra/AnalysisProperties.kt` | 이번 노트 입력만 | `inputs.priorNotes`, N 과 근거 줄 수 설정 |
| `api/.../analysis/presentation/api/dto/MeetingRelationsResultRequest.kt`, `core/.../dto/MeetingRelationsResult.kt` | 옛 RELATIONS 칸 | `meetingLinks`·`agendaLinks`(없어도 받음) |
| `core/.../project/application/GetProjectMeetingLinksService.kt`, `api/.../project/presentation/api/ProjectMeetingLinkController.kt`·`InternalProjectMeetingLinkController.kt` | (신규) | `GET /v1·/internal/v1/projects/{id}/meeting-links` |
| `core/.../project/application/RequestProjectSummaryOnKnowledgeChanged.kt` | 개념 요약 생성 계기 | 삭제(생성 중단). 되묻기·callback·조회는 ② 까지 둡니다 |

## 순서

### 1. 안건 행 모델과 저장소

- 바꾸는 것: 마이그레이션, `Agenda`·`AgendaSettlement`, `AgendaRepository` 포트, `NoteAgendaEntity` 확장과 문장 엔티티, 구현
- 검증: `./gradlew :core:test --tests '*AgendaSettlementTest'`, 루트 `./gradlew :test --tests '*AgendaRepositoryImplIT' --tests '*NoteAgenda*'`
- 되돌리기: 이 커밋 revert. 테이블은 비어 있습니다

### 2. 안건 API 와 노트 토픽 메시지 — ai 짝 검사용으로 push

- 바꾸는 것: 내부·공개 GET/PUT, 노트 잠금 아래에서 하는 409 판정(ai 는 회의가 끝났으면, 웹은 회의가 시작됐으면), 철회 명제를 읽을 때 빼기, `NoteAgendasChangedEvent` 와 `NOTE_AGENDAS_CHANGED`, DocsTest·ApiTest, `asyncapi.yml`
- 검증: `./gradlew :api:test --tests '*NoteAgenda*'`, 루트 `./gradlew test --tests '*NoteAgenda*ApiTest'`, `./gradlew :realtime:test`, `npx --yes @asyncapi/cli validate asyncapi.yml`
- 되돌리기: 이 커밋 revert. 사전 안건 개별 CRUD 가 되살아납니다
- 이 단계 뒤 APP 브랜치를 push 하고 브랜치와 SHA 를 ai(ff·09)에 알립니다

### 3. callback sections 로 안건 행 교체와 검토 요약 새 필드

- 바꾸는 것: SUMMARY DTO 의 두 모양 받기, 새 모양이면 같은 트랜잭션에서 행 교체·ref 해석(요청 단위로 고정)·이벤트, 옛 모양이면 그것으로 행 만들기, 문장의 근거 명제가 그 안건 안인지 검사(어기면 callback 전체 거절), 검토 요약 `agendas`·`agendaId`
- 검증: 루트 `./gradlew test --tests '*ReceiveMeetingAnalysisCallbackService*'`(누적 callback 에서 같은 ref → 같은 id, 재분석에서 agendaId 유지), `./gradlew :api:test --tests '*MeetingReview*DocsTest'`
- 되돌리기: 이 커밋 revert. 이미 교체된 행은 남지만 읽는 화면은 2 의 GET 하나입니다

### 4. 옛 데이터 이관

- 바꾸는 것: `BackfillNoteAgendasRunner`(원천 우선순위, 확정 기준점이 빈 노트만, 실패한 노트는 건너뛰고 개수만 로그)
- 검증: 루트 IT 로 세 원천과 이미 행이 있는 노트를 하나씩 확인
- 되돌리기: 이 커밋 revert. 채운 행은 남지만 해는 없습니다

### 5. `priorNotes` 와 회의 간 연결 받기

- 바꾸는 것: 요청 본문에 같은 프로젝트에서 이번보다 먼저 시작해 끝난 노트 N 개를 싣기(RELATIONS_RETRY 포함), RELATIONS DTO 에 두 목록 추가, 범위 검사에서 두 목록을 빼고 source 만 기존 규칙으로 보기, sections 없이 온 `agendaLinks` 버리기
- 검증: 루트 `./gradlew test --tests '*MeetingAnalysis*'`, `./gradlew :api:test --tests '*MeetingAnalysis*'`
- 되돌리기: 이 커밋 revert. 옛 ai 는 두 목록을 보내지 않습니다

### 6. 프로젝트 meeting-links 조회

- 바꾸는 것: 최근 노트 N 개의 안건 행과 latestRelations callback 을 모으는 서비스, 끝점은 같은 프로젝트 노트에서만 찾기, 공개·내부 컨트롤러 두 개, DocsTest
- 검증: `./gradlew :api:test --tests '*MeetingLink*'`, 루트 ApiTest(다른 프로젝트를 가리키는 연결이 빠지는지)
- 되돌리기: 이 커밋 revert

### 7. 개념 요약 생성 중단

- 바꾸는 것: `RequestProjectSummaryOnKnowledgeChanged` 와 그 시험 삭제. 이벤트를 듣는 곳이 없어지면 `ProjectKnowledgeChangedEvent` 발행도 함께 지웁니다(발행 다섯 곳)
- 검증: `./gradlew :core:test`, 루트 `./gradlew test --tests '*Project*'`
- 되돌리기: 이 커밋 revert

## 마지막 관문

6·7 이 끝나고 PRO 브랜치로 squash 하기 전에 워크트리에서 `./gradlew spotlessCheck build`, `./gradlew clean openapi3`, `npx --yes @asyncapi/cli validate asyncapi.yml` 을 한 번 돌립니다. CI 는 `CI_TESTS=true` 일 때만 테스트를 돌기 때문에 로컬 실행이 유일한 테스트입니다. 그 뒤 docs 계약 미러를 skill `pr-flow` 절차로 옮깁니다.

## 안 하는 것

- **server ② (지우기)**: 검토 요약 옛 필드, `ProposalKind.AGENDA` 와 옛 명제 행, 사전 안건 테이블과 에이전트 안건 도구, `inputs.agendas`, 이관 러너, 개념 요약 코드. web 배포 뒤에 나가므로 별도 이슈로 만듭니다(번호는 ① 병합 때)
- 연결 전용 테이블, 연결 단위 거절, 되돌리기 기록(10-12 사용자 결정)
- 안건 이력, 멱등 키, base 불일치 409
- 안건 제목 검색 색인(ai DB 몫)
