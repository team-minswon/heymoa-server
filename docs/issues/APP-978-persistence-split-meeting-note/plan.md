# 영속 분리 2 — 회의 · 노트 · 참여자 · 안건 — 구현 기록

- 이슈: APP-978 (PRO-57-I39, 선행 I38 = APP-976). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I39-persistence-split-meeting-note.md`
- 규약은 APP-949(알림)·APP-976(녹음 세션)가 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence 의 `Row`). 스키마·마이그레이션·API 변경 없음
- 「회의」는 별도 엔티티가 아니라 `Note` 의 열(`meetingStatus`·`meetingStartedAt` …)이다. 이 묶음의 엔티티는 **`Note`·`NoteAgenda`·`NoteParticipant` 셋**이다(`entity-declarations.txt` 의 `note/domain/*`)

## 변경 목록 (엔티티 대응표)

| 전 (`core`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `note/domain/Note` | `Note` (`create`·`restore`, 시작·중지·종료·봉인·오디오 표시·제목 메서드는 그대로) | `NoteEntity` | `notes` |
| `note/domain/NoteAgenda` | `NoteAgenda` (`create`·`restore`, `edit`) | `NoteAgendaEntity` | `note_agendas` |
| `note/domain/NoteParticipant` | `NoteParticipant` (`member`·`guest`·`restore`, `linkToAccount`) | `NoteParticipantEntity` | `note_participants` |

- 엔티티는 `AuditableJpaEntity` 를 상속하고 `from(model)`·`toDomain()`·`reflect(model)` 을 가진다. `projectId`·`noteId`·`createdBy` 처럼 처음에만 쓰는 열은 `reflect` 가 건드리지 않는다. 열 선언(`@Column` 길이·nullable·updatable)은 원본 그대로 옮겨 `ddl-auto: validate` 를 통과한다
- JPA 저장소 셋은 `…Entity` 를 다룬다. `NoteJpaRepository` 의 비관적 락 변종(`findByIdForUpdate`·`findAllByIdInForUpdate`)과 **`order by n.id`** 는 영속 모듈에 그대로 있고 JPQL 의 엔티티 이름만 `NoteEntity` 가 됐다. 안건의 `findAllByNoteIdOrderByIdAsc`(만든 순서)도 그대로다
- `…RepositoryImpl.save`/`saveAll` 은 저장된 모델을 돌려준다(id 없으면 `from`, 있으면 읽어서 `reflect`). 삭제는 모델의 id 로 한다(`deleteById`)
- Q 타입: 다른 도메인의 Dao 아홉이 `QNote`·`QNoteParticipant` 를 조인하던 것을 `QNoteEntity`·`QNoteParticipantEntity` 로 바꿨다(`ScopeQueryDaoImpl`·`InternalAgentContextQueryDaoImpl`·`InternalTranscriptSyncQueryDaoImpl`·`AgentMeetingQueryDaoImpl`·`TranscriptAnalysisSnapshotQueryDaoImpl`·`ProjectKnowledgeQueryDaoImpl`·`WorkspaceGuestLinkQueryDaoImpl`·`WorkspaceGuestQueryDaoImpl`·`SpeakerAssignmentRepositoryImpl`, 그리고 `NoteQueryDaoImpl` 자신). 식별자 이름만 바뀌고 쿼리 형태는 같다
- 조회 투영: `core` 의 `@QueryProjection` 셋을 뗐다.

| 전 (`core` `note/application/dto`) | 후 |
|---|---|
| `NoteParticipantProjection` (`@QueryProjection`, 포트가 돌려줌) | 어노테이션 없는 일반 `NoteParticipantProjection` + `persistence` 의 `NoteParticipantRow`(`@QueryProjection`, `toProjection()`) |
| `NoteProjection` (DAO 안에서만 씀) | `persistence` 의 `NoteRow` 로 이동. `NoteTimingSnapshot` 은 `core` 의 `NoteTimingSnapshot.kt` 로 갈랐다 |
| `NoteRecordingMetricProjection` (DAO 안에서만 씀) | `persistence` 의 `NoteRecordingMetricRow` 로 이동 |

### `flush`·`refresh` 를 요구하던 포트 — 회의 종료 응답

`NoteRepository` 의 `flush()`·`refresh(note)` 는 **엔티티를 쥐고 있어야** 성립하는 쌍이었다(`@LastModifiedDate` 는 flush 때 갱신되고 메모리 값은 나노초라, 응답에 그대로 실으면 직후 GET 의 마이크로초 값과 달라진다). 모델은 엔티티를 안 쥐므로 둘을 지우고 하나로 바꿨다.

| 전 | 후 |
|---|---|
| `EndMeetingService`: `note.endMeeting` → … → `noteRepository.flush()` → `noteRepository.refresh(note)` → 같은 `note` 로 응답·이벤트 | `noteRepository.saveAndRefresh(ended)` 가 `save` + `saveAndFlush` + `refresh` 하고 **DB 가 저장한 그대로 되읽은 새 모델**을 돌려준다. 응답·이벤트·시작자 조회는 그 반환값(`note`)을 쓴다 |

- `saveAndRefresh` 는 회의 종료 한 곳만 쓴다. 대부분의 `save` 는 되읽지 않는다(불필요한 SELECT 와 flush 시점 변화를 피함)
- 응답 값이 같다는 증거: 기존 `종료 응답은 직후 노트 조회와 같은 값을 돌려준다`(NoteResult 전체 동등)에 더해 **새 통합 테스트** `EndMeetingServiceIT.종료 응답의 갱신 시각은 직후 조회한 노트의 갱신 시각과 같다`(`updatedAt` 같음 + 마이크로초 정밀도 + `createdAt` 같음). 포트 단위로 `NoteRepositoryIT.저장 뒤 되읽어 돌려주는 감사 시각은 DB 가 저장한 마이크로초 정밀도다`

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

노트는 모두 **잠근 한 인스턴스를 바꾼 뒤 그 인스턴스를 `save`** 한다(같은 트랜잭션의 `save` 가 잠긴 엔티티를 갱신하므로 `PESSIMISTIC_WRITE` 는 그대로다). 동기 이벤트 리스너(`CreateDiarizationJobOnMeetingEnd` 가 `findById` 로 읽는 `audioRetained`·`recordingSeal`·`meetingStatus`)가 값을 보는 자리는 **이벤트 발행 앞**에 저장한다.

| 위치 | 전 | 후 |
|---|---|---|
| `UpdateNoteService` | `updateTitle` 만, 커밋 때 변경 감지 | `updateTitle` 뒤 `save`. 응답은 반환값 |
| `UpdateNoteAgendaService` | 안건 `edit` 만 | `edit` 뒤 `save`. 응답은 반환값 |
| `GuestLinkNoteAdapter.linkParticipantsToAccount` | 참여 기록 `linkToAccount` 만 | `findAllByIdIn` 한 목록에 `linkToAccount` 뒤 `saveAll`. 삭제 → flush → 이음 순서는 그대로 |
| `StartTranscriptionSessionService.start` | `startMeetingBy` 만 | `startMeetingBy` 직후 `save`(세션 `save`+`flush` 앞). `NoteRepository` 를 새로 받는다 |
| `InterruptOpenTranscriptionSessionHandler.interrupt` (호출자 3곳: 시작·워치독 `CloseStale…`·회의 종료 정리) | `pauseMeeting`·`markMeetingStartedAt`·`seal`·`markAudioRetained` 가 커밋 때 반영 | 네 변경 뒤 한 번 `save`, `NoteRecordingStoppedEvent` 발행 **앞**. `NoteRepository` 를 새로 받는다 |
| `SettleTimedOutMeetingAudioHandler.settle` | `seal(TRUNCATED)`·`markAudioRetained` | 둘 뒤 `save`, `NoteAudioSealedAfterMeetingEndEvent` 발행 앞 |
| `TranscriptionSessionLifecycleHandler.activate` (만료된 READY) | `pauseMeeting` 한 채 예외를 던진다. `noRollbackFor` 라 커밋 때 변경 감지가 썼다 | 던지기 **전에** `save` |
| `TranscriptionSessionLifecycleHandler.activate` (최초 시작 시각) | `markMeetingStartedAt` | 뒤에 `save` |
| `TranscriptionSessionLifecycleHandler.sealAudio` | `markAudioRetained`·`seal` | 둘 뒤 `save`, `NoteAudioSealedAfterMeetingEndEvent` 발행 앞 |
| `TranscriptionSessionLifecycleHandler.resealClosed` | `markAudioRetained` | 뒤에 `save`, 이벤트 발행 앞 |
| `TranscriptionSessionLifecycleHandler.complete`·`interrupt` | `pauseMeeting` | 뒤에 `save`(이벤트 발행 앞) |
| `EndMeetingService.end` | `endMeeting` + 위 핸들러의 변경 → `flush`·`refresh` | 위 `saveAndRefresh` |

**변경 감지가 아니라서 그대로인 곳.** `CreateNoteService`·`CreateNoteAgendaService`·`CreateNoteGuestParticipantService`·`ReplaceNote*ParticipantsService`·`NoteParticipantJoinHandler` 는 새 행이라 `save`/`saveAll` 이 원래 명시였다. `DeleteNoteService`·`DeleteNoteAgendaService` 의 삭제는 모델의 id 로 지운다. 읽기만 하는 곳(`NoteAccessHandler` 의 `findById`·`NoteResult` 조립, 분석·제안·프로젝트·에이전트의 `NoteRepository.findById`)은 변경 감지에 기대지 않는다. `PersistTranscriptSegmentHandler`(realtime)는 노트를 잠그고 읽기만 한다.

모델은 영속 컨텍스트에 안 붙어 있으므로 **`save` 를 빼면 조용히 반영되지 않는다**. 위 목록이 이 묶음의 전부이고 통합 테스트(`StartTranscriptionSessionServiceIT`·`TranscriptionSessionLifecycleHandlerIT`·`CloseStaleTranscriptionSessionsServiceIT`·`SettleTimedOutMeetingAudioHandlerIT`·`EndMeetingServiceIT`·`UpdateNoteAgendaServiceIT`·`LinkWorkspaceGuestServiceIT`·`NoteControllerApiTest`)가 반영 여부를 본다.

## `save` 반환값을 쓰는 지점

- `CreateNoteService`: 새 노트의 `save` 반환값에서 `id`(참여자 저장·응답·로그)와 `createdAt`·`updatedAt`(응답)을 쓴다 — 기존 코드가 이미 반환값을 썼다
- `UpdateNoteService`·`UpdateNoteAgendaService`: 반환값으로 응답을 만든다(응답의 `updatedAt` 은 저장 전 값 — 변경 감지 시절에도 flush 전 엔티티 값이었다. 동작 불변)
- `CreateNoteAgendaService`: 반환값의 `id`·`createdAt` 을 응답·로그에 쓴다(기존 그대로)
- `CreateNoteGuestParticipantService`·`NoteParticipantJoinHandler`: `saveAll(...).single()` 의 `id` 를 쓴다(기존 그대로)
- `EndMeetingService`: `saveAndRefresh` 반환값(위)
- 그 밖의 `save`(전사 핸들러·시작 서비스·`GuestLinkNoteAdapter`)는 id 가 있는 모델의 갱신이라 반환값을 버린다
- **저장 뒤 그 인스턴스를 읽던 테스트 준비 코드**: `Fixtures.note` 는 `NoteStore.saveAndFlush` 의 반환값을 돌려준다(전에도 저장소의 반환값이었다). `NoteDeleteCascadeIT` 의 참여 기록 준비는 `NoteParticipantRepository.saveAll(...).single()` 의 반환값을 쓴다. 그 밖에 넘긴 인스턴스의 `id` 를 저장 뒤에 읽던 곳은 없다(`NoteRepositoryIT` 의 실패 케이스는 id 를 안 읽는다)

## 테스트 준비 코드 변경 (단언 변경 0)

- `persistence/src/testFixtures/.../NoteStore` 를 더했다. `TranscriptionSessionStore`(APP-976)와 같은 모양으로 포트(`NoteRepository`)를 거치고, 포트에 없는 존재 확인·id 삭제·flush 만 `NoteJpaRepository` 를 쓴다. `Fixtures` 의 생성자 인자와 `note()` 가 이것을 쓴다
- Spring Data 저장소를 직접 부르던 테스트 17개 파일은 타입과 이름만 `NoteJpaRepository`/`noteJpaRepository` → `NoteStore`/`noteStore`(변수명이 `notes` 인 곳은 타입만): `GetAgentChatMessagesServiceIT`·`GetInternalTranscriptSegmentsServiceIT`·`GetInternalTranscriptUpdatesServiceIT`·`InternalTranscriptSyncQueryDaoImplIT`·`EndMeetingServiceITSupport`·`SettleTimedOutMeetingAudioHandlerIT`·`DeleteNoteServiceIT`·`NoteDeleteCascadeIT`·`NoteQueryDaoIT`·`NoteRepositoryIT`·`ProjectControllerApiTest`·`NoteSteps`·`CloseStaleTranscriptionSessionsServiceIT`·`PersistTranscriptSegmentHandlerIT`·`StartTranscriptionSessionServiceIT`·`TranscriptionSessionLifecycleHandlerIT`·`TranscriptionPersistenceBehaviorIT`
- `EndMeetingServiceITSupport.startService` 와 core 단위 테스트(`InterruptOpenTranscriptionSessionHandlerTest`·`StartTranscriptionSessionServiceTest`)는 새 생성자 인자(`NoteRepository`)를 더했다. `SettleTimedOutMeetingAudioHandlerTest`·`TranscriptionSessionLifecycleHandlerTest` 의 목 `NoteRepository` 에 `save` 스텁(`answers { firstArg() }`)을 더했다 — 모델이 영속 컨텍스트에 안 붙어 서비스가 `save` 를 부른다
- `CoreEntityOpenTest` 의 core 엔티티 목록에서 `Note` 를 뺐다(더는 core 의 엔티티가 아니다)
- **단언이 아닌 제목을 바꾼 곳이 둘이다**(`TranscriptionPersistenceBehaviorIT`, 준비 코드에 `NoteRepository.save` 를 더했다):
  - `세션은 명시 저장하고 회의는 변경 감지로 두 변경이 커밋에 실린다` → `세션과 회의를 명시 저장하면 두 변경이 커밋에 실린다`(회의도 이제 명시 저장이다. 이 시험의 APP-976 개명 전 이름은 `save 없이 변경 감지로 …` 였다)
  - `롤백한 트랜잭션의 변경 감지 결과는 남지 않는다` → `롤백한 트랜잭션의 노트 변경은 남지 않는다`(노트를 `save` 한 뒤 롤백해도 남지 않는다는 같은 주제. `save` 가 없으면 이 시험은 아무것도 검증하지 못하므로 저장을 더했다)
- 새 시험: `NoteRepositoryIT` 3건(저장하면 id·감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다 / 바꾼 모델은 저장해야 반영된다 / 저장 뒤 되읽은 감사 시각은 마이크로초 정밀도다), `EndMeetingServiceIT` 1건(위)

## 노트 잠금 순서 (APP-971 시험)

노트 → 세션 순서 시험(`TranscriptionPersistenceBehaviorIT.세션을 잠글 때 회의 행을 먼저 잠근 채 세션 행을 기다린다` 와 `CloseStaleTranscriptionSessionsServiceIT`·`TranscriptionSessionLifecycleHandlerIT` 의 잠금 경합 시험)는 **단언을 바꾸지 않고** 통과한다. `NoteSessionLock.kt` KDoc 에 「노트와 세션 모두 명시 저장이고 동기 리스너가 읽는 값은 발행 앞에 저장한다」를 더했다. 락 시험 두 곳(`lockNoteThenSession` 을 호출하는 람다)은 이미 모델을 돌려주는 포트를 쓰므로 바뀌지 않았다.

## 증거

| 기준 | 결과 |
|---|---|
| I06(APP-971)의 노트 잠금 순서 시험이 단언을 바꾸지 않고 통과 | 위. 전체 `build` 통과 |
| 회의 종료 응답의 `updatedAt` 이 이어서 조회한 노트의 `updatedAt` 과 같다는 통합 테스트 | `EndMeetingServiceIT.종료 응답의 갱신 시각은 직후 조회한 노트의 갱신 시각과 같다` 통과 |
| 변경 감지 의존 지점 목록과 처리 결과 | 위 표 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(통합 컨텍스트가 `NoteEntity` JPQL 을 기동 때 검증) |
| 마이그레이션 변경 | 0개 |
| 계약 해시 | `contract.sh` 로 기준(`base-contract.sha256`)과 맞댐: 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 처리 시점 | 작업 트리와 이 이슈 시작 커밋(`8b585035`)의 `listeners.sh gen` 결과를 맞댐: 차이 없음(66줄). 저장소의 `baseline/listeners.txt` 는 프로젝트 브랜치가 앞선 이슈들을 병합하며 이미 기준 커밋 `c0c98a8a` 와 달라져 `compare` 가 이 이슈와 무관한 줄로 1 을 낸다(`ProjectAnalysisLifecycleLog`·`@Order` 줄 등) |
| 인벤토리 | 같은 방법으로 시작 커밋과 맞댐: 차이는 테스트 지원 빈 `noteStore NoteStore` 한 줄(`beans (1277)` → `(1278)`)뿐이고 `rest`·`scheduled`·`event-listeners` 등은 같다. 저장소의 `baseline/inventory.txt` 도 같은 이유로 stale 하다 |
| 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 **감소 0**. 늘어난 것 8건: `EndMeetingServiceIT` 1, `NoteRepositoryIT` 3, `NotificationRepositoryImplIT` 2(APP-949), `TranscriptionSessionRepositoryIT` 2(APP-976). 이름이 바뀐 것 2건(위, `TranscriptionPersistenceBehaviorIT`). 전체 3032건 통과 |
| 전체 `clean spotlessCheck build` | 통과 (3분 43초) |

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: 3줄 삭제(`note/domain/Note.kt`·`NoteAgenda.kt`·`NoteParticipant.kt`), 추가 0
- `backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`·`presentation-infra-imports.txt`: 변화 없음(노트 파일 줄이 원래 없었다. `core-infra-imports.txt` 의 `AuditableEntity` 줄은 아직 안 가른 다른 도메인이 쓴다)

## 설계와 달라진 것

없습니다. 이슈 「하는 것」 세 항목을 그대로 했다. 다만 이슈 문구와 실제를 맞춘 점이 둘이다.

- 이슈는 `flush`·`refresh` 를 「같은 응답 값이 나오는 흐름으로 바꾼다」고만 정했고 방식은 열려 있었다. **포트의 `flush`/`refresh` 를 지우고 `saveAndRefresh` 하나로 합쳤다** — 모델이 엔티티를 안 쥐므로 따로 부를 방법이 없다. 되읽기는 회의 종료에만 쓴다
- 「회의」를 별도 애그리거트로 가르지 않았다 — 코드에 회의 엔티티가 없고 회의 상태는 `Note` 의 열이다(이슈의 rg 목록도 `note/domain/*` 셋)

## 범위 판단

- 노트와 전사 세션은 한 트랜잭션 단위(`BoundaryRuleTest` `UNITS`)다. 이 이슈는 단위를 바꾸지 않았고 노트 → 세션 잠금 순서·진입점(`MEETING_LIFECYCLE_ENTRYPOINTS`)도 그대로다
- 노트를 읽는 다른 도메인(분석·제안·프로젝트·에이전트·화자 분리)의 서비스는 `NoteRepository.findById…` 의 반환 타입이 그대로 `Note` 라 코드를 안 고쳤다. 다른 도메인 Dao 의 Q 타입 이름만 위 아홉 곳에서 바뀌었다(범위 안: 노트 엔티티를 가리키는 참조)

## 남은 위험 · 충돌 가능 파일

- **APP-954(#411) 병합 뒤 프로젝트 브랜치 위로 리베이스했고 충돌을 직접 풀었다.** 충돌은 전부 이 이슈가 `NoteJpaRepository` → `NoteStore` 로 바꾼 줄과 APP-954 가 `Transcript*Store` 로 바꾼 줄이 이웃한 import·생성자 인자 줄(`PersistTranscriptSegmentHandlerIT`·`StartTranscriptionSessionServiceIT`·`TranscriptionSessionLifecycleHandlerIT`·`CloseStaleTranscriptionSessionsServiceIT`·`TranscriptionPersistenceBehaviorIT`·`NoteDeleteCascadeIT`·`GetInternalTranscript{Segments,Updates}ServiceIT`·`EndMeetingServiceITSupport`)과 `AgentMeetingQueryDaoImpl` import 였고, 양쪽을 둘 다 살려 풀었다(APP-954 가 옛 `QTranscriptSegment` import 를 `transcriptSegmentEntity as transcriptSegment` 별칭으로 바꿨으므로 그쪽을 따랐다). `entity-declarations.txt`·`architecture.md`·`Fixtures.kt` 는 자동 병합됐다. 리베이스 뒤 전체 `clean spotlessCheck build` 를 다시 통과시켰다

- `harness/rules/architecture.md`: 「엔티티는 스스로를 지킵니다」 첫 문장(가른 애그리거트 목록)과 규약 표 뒤 새 문단(`명시 저장에서 지켜야 하는 것 셋`). 병렬 APP-954(I57, 전사 발화·공백·오디오 객체)도 같은 첫 문장·표 주변을 건드릴 수 있다 — 첫 문장은 같은 줄이라 합치기만 하면 된다
- `src/test/resources/boundary/entity-declarations.txt`: 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답이다
- `persistence/src/testFixtures/.../Fixtures.kt`: import 한 줄(`NoteJpaRepository` 삭제)·생성자 인자 한 줄(`noteStore: NoteStore`)·`note()` 한 줄. 병렬 이슈가 같은 생성자 인자 목록을 건드리면 import 블록·인자에서 충돌할 수 있다
- `src/test/kotlin/.../PersistTranscriptSegmentHandlerIT.kt`·`TranscriptionSessionLifecycleHandlerIT.kt`·`TranscriptionPersistenceBehaviorIT.kt`·`CloseStaleTranscriptionSessionsServiceIT.kt`·`StartTranscriptionSessionServiceIT.kt`·`InternalTranscriptSyncQueryDaoImplIT.kt` 등 전사 시험: 노트 저장소 변수만 바뀌었지만 APP-954 가 같은 파일(발화·공백·오디오 객체 준비 코드)을 고치면 import·생성자 줄이 겹칠 수 있다
- `TranscriptionSessionLifecycleHandlerTest`(core)·`TranscriptionPersistenceBehaviorIT`: 목 `NoteRepository` 선언 줄과 두 시험 이름
- 도메인 모델의 `save` 누락은 컴파일이 못 잡는다. 이 묶음의 읽고 바꾸는 자리는 위 목록이 전부이고, 새로 노트를 바꾸는 서비스를 더하는 쪽은 **바꾼 뒤 `save`, 동기 리스너가 읽으면 발행 앞**을 지켜야 한다
- 같은 행의 모델을 한 트랜잭션에서 둘 들고 둘 다 저장하면 나중 `save` 가 앞의 변경을 되돌린다(스냅샷). 지금 호출 흐름에는 없고(잠근 한 인스턴스를 모든 핸들러에 넘긴다) architecture.md 에 규칙으로 적었다
- `NoteRepositoryImpl.saveAndRefresh` 는 트랜잭션 안에서만 부를 수 있다(`refresh`). 회의 종료는 `TransactionTemplate` 안이다
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다
