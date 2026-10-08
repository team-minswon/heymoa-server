# 영속 분리 8 — 화자 분리 · 아웃박스 — 구현 기록

- 이슈: APP-948 (PRO-57-I45, 선행 I39 = APP-978·I07 = APP-975). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I45-persistence-split-diarization-outbox.md`
- 규약은 APP-949·APP-976·APP-978·APP-983·APP-985가 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence 의 `Row`). 스키마·마이그레이션·API 변경 없음
- 이슈의 엔티티 목록(`rg -l '^@(Entity|Embeddable)([(]|$)' -g '**/com/heymoa/diarization/**' -g '**/com/heymoa/outbox/**'`)은 `@Entity` 5개(`DiarizationJob`·`DiarizationTurn`·`SpeakerAssignment`·`SegmentSpeakerAssignment`·`OutboxEvent`)와 `@Embeddable` 1개(`DiarizationSegmentMapping`)다. `entity-declarations.txt` 의 여섯 줄이 이 여섯 클래스를 가리킨다

## 변경 목록 (엔티티 대응표)

| 전 (`core`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `DiarizationJob` | `DiarizationJob` (`create`·`restore`, `id: String?`, 매핑은 `Lazy`) | `DiarizationJobEntity` | `diarization_jobs` |
| `DiarizationSegmentMapping` (`@Embeddable`) | 일반 `data class` | `DiarizationSegmentMappingEmbeddable` | `diarization_segment_mappings` |
| `DiarizationTurn` | `DiarizationTurn` (`create`·`restore`) | `DiarizationTurnEntity` | `diarization_turns` |
| `SpeakerAssignment` | `SpeakerAssignment` (`create`·`restore`, `assignTo`) | `SpeakerAssignmentEntity` | `speaker_assignments` |
| `SegmentSpeakerAssignment` | `SegmentSpeakerAssignment` (`create`·`restore`, `assignTo`) | `SegmentSpeakerAssignmentEntity` | `segment_speaker_assignments` |
| `OutboxEvent` | `OutboxEvent` (`of`·`restore`, `id: Long?`, 감사 시각 null → 채워짐) | `OutboxEventEntity` | `outbox_events` |

- 감사 시각은 아웃박스만 모델에 싣는다(`OutboxEventRepositoryIT` 가 `createdAt` 을 읽는다). 화자 분리 쪽은 읽는 곳이 없어 싣지 않았다(APP-985 와 같은 판단)
- `DiarizationJob` 의 도메인 규칙(lease 해제·인터럽트·원문 상한·매핑 완료)은 코드 그대로 모델이 갖는다. `protected set` 은 `private set` 이 됐다
- 쿼리 Q 타입: `QDiarizationJob`·`QDiarizationTurn`·`QSpeakerAssignment`·`QSegmentSpeakerAssignment`·`QDiarizationSegmentMapping` → `…Entity`/`…Embeddable`. 바뀐 범위는 `diarization` 의 영속 Dao 둘과, 이 엔티티를 조인하는 다른 도메인 Dao 넷(`MeetingAnalysisSourceQueryDaoImpl`·`SpeakerAssigneeQueryDaoImpl`·`TranscriptQueryDaoImpl`·`WorkspaceGuestLinkQueryDaoImpl`)의 import 줄이다. 별칭으로 맞춰 쿼리 본문은 같다
- JPQL 의 엔티티 이름: `DiarizationJobJpaRepository`(여섯 쿼리), `OutboxEventJpaRepository`(두 쿼리). 네이티브 `claimNextId`·`claimPendingIds`·`claimPendingId`(SKIP LOCKED)는 그대로

## 조회 투영

| 전 (`core` `diarization/application/dto`) | 후 |
|---|---|
| `SpeakerSegmentProjection`·`SpeakerTurnProjection`·`DiarizationJobStatusProjection`·`AssignedSpeakerProjection` (`@QueryProjection`) | 어노테이션 없는 일반 `data class` + `persistence` 의 `SpeakerSegmentRow`·`SpeakerTurnRow`·`DiarizationJobStatusRow`·`AssignedSpeakerRow`(`@QueryProjection`, `toProjection()`) |

## 일련 식별자(OutboxEvent IDENTITY)와 알림

- 저장 뒤 생긴 `id`·`createdAt` 은 `save` 반환값에만 채워진다. 넘긴 인스턴스는 `id` null 로 남는다(`OutboxEventSaveIT`)
- `OutboxEventRepositoryImpl.save`: id 없음 = 새 행, 저장하고 `OutboxEventSaved(id)` 를 낸다(전과 같다). **id 있음 = 집은 행의 발행·실패·미룸 표시를 반영하는 저장이라 알림을 내지 않는다.** 전에는 변경 감지라 이 경로에 `save` 가 없었다. 알림을 내면 발행한 행마다 kick 이 한 번 더 나가므로 갈랐다
- 잠금 건너뛰기(`claimPendingIds`·`claimPendingId`)와 `MANDATORY` 전파는 영속 모듈에 그대로다. 집은 행은 엔티티로 읽어 `toDomain()` 으로 돌려주고, 같은 트랜잭션의 `save` 가 영속 컨텍스트의 같은 엔티티에 `reflect` 한다

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

| 위치 | 전 | 후 |
|---|---|---|
| `PublishOutboxHandler.publish` | `deferUntil`·`markPublished`·`markFailed` 만, 커밋 때 변경 감지 | 세 경로(미룸·발행·실패) 모두 **끝에서 `repository.save(event)`** (미룸은 return 앞) |
| `DiarizationJobStateHandler.releaseLease` | `job.releaseLease` 만 | 놓았으면 `save` (남의 lease 라 `false` 면 안 바꿨으므로 저장 없음) |
| `DiarizationJobStateHandler.interrupted` | `job.interrupt` 만 | `NOT_OWNER` 가 아니면 `save` |
| `DiarizationJobStateHandler.finish` | `job.awaitReview` 만 | 바꿨을 때만 `save` |
| `ReceiveDiarizationResultHandler.receive` | `keepRawResult`·`awaitReview`·`completeMapping` 만 | 종결 세 경로(실패·빈 결과·정상) 끝에서 `save`, **정상·빈 결과는 `DiarizationCompletedEvent` 발행 앞** (리스너는 커밋 뒤라 영향은 없으나 규약대로) |
| `DiarizationJobRepositoryImpl.claimNext` | 엔티티에 `startAssembling` | 저장소 안에서 모델로 옮겨 `startAssembling` 후 `reflect` (포트는 그대로) |
| `AssignSpeakerLabelHandler.assign` | `existing.assignTo` 만 | 뒤에 `assignmentRepository.save(existing)` |
| `AssignSegmentSpeakerService.invoke` | `existing.assignTo` 만 | 뒤에 `assignmentRepository.save(existing)` |

테스트 준비 코드 중 변경 감지에 기댄 곳에 `save` 를 더했다(단언은 안 바뀜): `OutboxEventRepositoryIT`(`markPublished`·`markFailed` 여섯 곳), `OutboxPersistenceBehaviorIT`, `DiarizationJobStateHandlerIT`(경합 시험의 `completeMapping`), `ReadMeetingAnalysisSourceHandlerIT`(`completeMapping`), 단위 `PublishOutboxHandlerTest` 의 목 저장소에 `save` 응답.

변경 감지가 아니라서 그대로인 곳: 턴 저장(새 행), 잡 최초 저장(`CreateDiarizationJobOnMeetingEnd`), 조건부 UPDATE(`recordMerged`·`recordSubmitted`, 포트가 직접), 발화 화자 라벨 저장(`MapSpeakersToSegmentsHandler`, APP-954 가 이미 `save`).

## `save` 반환값을 쓰는 지점

- `CreateDiarizationJobOnMeetingEnd`: `save` 반환 `job.id` 로 로그와 `DiarizationJobCreatedEvent` (전과 같다)
- `DiarizationTurnRepository.saveAll`: 반환 목록의 크기만 쓴다(`ReceiveDiarizationResultHandler.saved.size`)
- `OutboxEventRepository.save`: 호출 서비스 넷(`CreateWorkspaceInvitationService`·`CaptureProjectSummaryRequestHandler`·`CaptureMeetingAnalysisRequestHandler`·`DeleteNoteService`)은 반환값을 읽지 않는다. 읽는 곳은 테스트 준비 코드(`requireNotNull(repository.save(...).id)`)뿐이고 이미 반환값을 쓴다
- 저장 뒤 그 인스턴스를 읽던 테스트 준비 코드: 없다. 테스트 중 Spring Data 저장소를 직접 부르던 곳은 `OutboxEventJpaRepository` 를 쓰던 일곱 파일(`NoteControllerApiTest`·`DeleteNoteServiceIT`·`OutboxCommitKickIT`·`CaptureProjectSummaryRequestServiceIT`·`RequestProjectSummaryHandlerIT`·`RequestMeetingAnalysisServiceIT`·`RequestMeetingAnalysisHandlerIT`) → `OutboxEventStore`(testFixtures)로 바꿨다. 단언은 같다

## 지연 로딩 매핑 (APP-744 유지)

`diarization_segment_mappings` 는 수천 줄일 수 있어 잡을 읽을 때 싣지 않는다. 모델의 `mappings` 를 `Lazy` 로 두고 엔티티의 `toDomain()` 이 컬렉션을 읽는 함수를 넘긴다. `DiarizationJobJpaRepositoryIT`(「노트로 잡을 읽을 때 매핑을 같이 싣지 않는다」 SQL 한 문장 · 「매핑이 필요하면 따로 한 문장」 두 문장)가 단언을 바꾸지 않고 그대로 통과한다. `toDomain()` 은 컬렉션을 읽지 않으므로 잡을 읽는 포트 메서드(`findById`·`findByNoteId` 등)는 트랜잭션 없이도 전처럼 동작하고, `mappingResult` 를 처음 읽는 곳만 트랜잭션 안이어야 한다(전과 같다). `reflect` 는 `mappedAt` 이 바뀔 때만 컬렉션을 만진다.

## 새 시험 (새 Spring 컨텍스트 없음)

- `DiarizationRepositoryIT` 7건: 잡 저장 시 id 채움·넘긴 모델 불변 / 바꾼 잡은 저장해야 반영 / 처리 대상 되읽기(라벨 없는 줄 포함)·재저장 시 줄 수 불변 / 집은 잡 조립 중 반영·재집기 없음 / turn 저장·순서 / 화자 지정 저장해야 반영 / 발화 지정 삭제
- `OutboxEventSaveIT` 3건: 일련 식별자·감사 시각 채움·넘긴 모델 불변 / 새 행만 저장 알림 / 집은 행 표시는 저장해야 반영

## 증거

| 기준 | 결과 |
|---|---|
| I07 의 임대·아웃박스 동작 테스트가 단언을 바꾸지 않고 통과한다 | `DiarizationJobPersistenceBehaviorIT`·`OutboxPersistenceBehaviorIT`·`OutboxEventRepositoryIT`·`DiarizationJobJpaRepositoryIT` 통과. 바꾼 것은 준비 코드의 `save` 추가와 엔티티 클래스 이름(`DiarizationViewHandlerIT`·`DiarizationJobJpaRepositoryIT` 의 통계 이름)뿐, 단언 변경 0 |
| 공용 계층에 diarization·outbox 의 JPA 매핑 선언이 없다 | `rg -l '^@(Entity|Embeddable|Converter|MappedSuperclass)' core/src/main/kotlin/com/heymoa/diarization core/src/main/kotlin/com/heymoa/outbox` 결과 비어 있음. 영속 모듈에 일대일 대응(위 표). 예외 없음 |
| 컨텍스트 기동·JPQL 검증 | 최신 프로젝트 브랜치(APP-997 병합 `349b1d44`) 위로 rebase 한 뒤 `rm -rf build/kspCaches */build/kspCaches` + `clean spotlessCheck build` 통과(3분 47초). 통합 컨텍스트가 `…Entity` JPQL·`ddl-auto: validate` 를 기동 때 검증 |
| 마이그레이션 변경 | 0개 |
| 계약 해시 | `contract.sh build` 후 기준(`base-contract.sha256`)과 맞댐: 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 처리 시점 | `listeners.sh gen` 결과를 기준(`base-listeners.txt`)과 `diff`: 차이 없음 |
| 인벤토리 | 기준(`base-inventory.txt`)과 맞댐: 빠진 것 0. 늘어난 빈은 테스트 지원 빈(`…Store` 열 개, 이 이슈 것은 `outboxEventStore` 하나)과 선행 이슈의 Spring Data 빈 몇 개. `beans (1276)` → `(1290)` |
| 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 **이 이슈가 지우거나 개명한 것 0**. 전체 3052건 실패 0. 이 이슈가 더한 것 10건(`DiarizationRepositoryIT` 7·`OutboxEventSaveIT` 3). 기준에서 이름이 바뀐 3건은 선행 이슈 것이다(`MeetingReviewPersistenceBehaviorIT` 1 = APP-983, `TranscriptionPersistenceBehaviorIT` 2 = APP-978/976) |

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: 6줄 삭제(`diarization/domain/*` 다섯, `outbox/domain/OutboxEvent.kt`), 추가 0
- `backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`·`presentation-infra-imports.txt`: 변화 없음(diarization·outbox 의 두 줄은 `api` 소속 어댑터의 같은 모듈 내 import 로 이 이슈와 무관)

## 설계와 달라진 것

없습니다. 이슈 「하는 것」 세 항목을 그대로 했다. 이슈 문구와 실제를 맞춘 점이 셋이다.

- 아웃박스 `save` 가 id 있는 행(집은 행)에는 `OutboxEventSaved` 를 내지 않는다(위). 전에는 이 경로에 `save` 가 없어 알림도 없었으므로 외부 동작은 같다
- 화자 분리 잡의 `mappings` 는 이슈가 말한 「자식 컬렉션」이지만 도메인 모델이 평범한 리스트로 들면 APP-744(수천 줄을 매번 싣는 문제)가 되살아나므로 `Lazy` 로 들게 했다
- `claimNext` 의 `startAssembling` 은 포트 시그니처를 안 바꾸고 영속 모듈 안에서 모델을 거쳐 반영한다

## 범위 판단

- 다른 도메인 Dao 네 곳은 화자 분리 엔티티의 Q 타입 import 만 고쳤다(제안 이슈 APP-985 가 분석 Dao 를 고친 것과 같은 판단)
- `AuditableEntity`(core)는 아직 안 가른 다른 도메인이 쓰므로 그대로. 이 묶음은 더 이상 쓰지 않는다

## 남은 위험 · 충돌 가능 파일

- 병렬 APP-999(에이전트 계열)와 겹칠 수 있는 파일
  - `harness/rules/architecture.md`: 「엔티티는 스스로를 지킵니다」 첫 문장의 가른 애그리거트 목록과, 「명시 저장에서 지켜야 하는 것 셋」 바로 앞에 이 이슈가 더한 문단. 첫 문장은 같은 줄이라 합치기만 하면 된다
  - `src/test/resources/boundary/entity-declarations.txt`: 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답
  - `persistence/src/testFixtures/…/Fixtures.kt`: 이 이슈는 건드리지 않았다. 새 파일 `OutboxEventStore.kt` 만 더했다
  - 다른 도메인 Dao 의 Q import: `WorkspaceGuestLinkQueryDaoImpl`(APP-997 이 병합된 뒤 rebase 로 확인), `MeetingAnalysisSourceQueryDaoImpl`·`SpeakerAssigneeQueryDaoImpl`·`TranscriptQueryDaoImpl` 의 import 블록
- 도메인 모델의 `save` 누락은 컴파일이 못 잡는다. 이 묶음에서 읽고 바꾸는 자리는 위 목록이 전부이고, 새로 잡·아웃박스 행·화자 지정을 바꾸는 서비스는 **바꾼 뒤 `save`** 를 지켜야 한다(특히 `PublishOutboxHandler` 에 분기를 더할 때 그 경로의 `save`)
- `DiarizationJob.mappingResult` 는 여전히 트랜잭션 안에서 읽어야 한다 — 트랜잭션 밖에서 처음 읽으면 `LazyInitializationException` 이다(전과 같다). 지금 읽는 곳(`PyannoteWebhookControllerApiTest`·`DiarizationJobJpaRepositoryIT`)은 트랜잭션 안이다
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다
