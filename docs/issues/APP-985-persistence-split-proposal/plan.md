# 영속 분리 4 — 제안 · 관계 이벤트 — 구현 기록

- 이슈: APP-985 (PRO-57-I41, 선행 I39 = APP-978). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I41-persistence-split-proposal.md`
- 규약은 APP-949·APP-976·APP-978이 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence 의 `Row`). 스키마·마이그레이션·API 변경 없음
- 이슈의 엔티티 목록(`rg -l '^@Entity([(]|$)' -g '**/com/heymoa/proposal/**'`)은 6개, `@Embeddable` 은 4개(`ProposalKey`·`ProposalCitationKey`·`RelationOrigin`·`RelationEventCycle.Id`)다. `entity-declarations.txt` 의 proposal 아홉 줄이 이 열 개 클래스를 가리킨다(`RelationEventCycle.Id` 는 `RelationEventCycle.kt` 안)

## 변경 목록 (엔티티 대응표)

| 전 (`core` `proposal/domain`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence`) | 테이블 |
|---|---|---|---|
| `Proposal` | `Proposal` (`first`·`revise`·`close`·`restore`, `id: String?`) | `ProposalEntity` | `proposals` |
| `ProposalChange` | `ProposalChange` (`create`·`of`·`restore`, `id: Long?`) | `ProposalChangeEntity` | `proposal_changes` |
| `ProposalCitation` | `ProposalCitation` (`of`·`restore`) | `ProposalCitationEntity` | `proposal_citations` |
| `RelationEvent` | `RelationEvent` (`create`·`open`·`restore`) | `RelationEventEntity` | `relation_events` |
| `RelationEventCycle` (+ `Id`) | 일반 클래스 | `RelationEventCycleEntity` (+ `Key`) | `relation_event_cycles` |
| `TranscriptAnalysisRun` | `TranscriptAnalysisRun` (`start`·`restore`, `complete`·`reject`·`publish`) | `TranscriptAnalysisRunEntity` | `transcript_analysis_runs` |

| 전 `@Embeddable` (`core`) | 후 도메인 값 타입 | 후 임베디드 (`persistence`) |
|---|---|---|
| `ProposalKey` | 일반 `data class` | `ProposalKeyColumns` (`proposal_id`·`revision`) |
| `ProposalCitationKey` | 일반 `data class` | `ProposalCitationKeyColumns` (키 + `transcript_segment_id` + `role`) |
| `RelationOrigin` | 일반 `data class` | `RelationOriginColumns` (`origin_*` 열) |
| `RelationEventCycle.Id` | 일반 `data class` | `RelationEventCycleEntity.Key` |

- 관계 사건의 `source`/`target` 끝점과 `origin` 의 `@AttributeOverrides` 는 엔티티·`RelationOriginColumns` 로 그대로 옮겼다(열 이름·길이·nullable 동일). Q 경로(`proposal.key.proposalId`)는 그대로다
- 감사 시각(`createdAt`·`updatedAt`)은 도메인 모델에 싣지 않았다 — 이 묶음에서 읽는 곳이 없다(응답·투영 어디에도 없음). 필요해지면 `restore` 에 더한다
- `restore` 는 `init` 의 검증을 다시 지난다(`Proposal` 의 status/closeReason 조합, `RelationEvent` 의 순번·끝점). 저장 경로(`create`·`first`)가 이미 같은 검증을 지나 들어간 행이라 저장된 행이 걸릴 일이 없다. 내용 정규화(`ProposalContent.normalize`)는 `first`·`revise` 에서만 하고 `restore` 는 저장된 값을 그대로 쓴다(전에는 Hibernate 가 생성자를 건너뛰어 읽을 때 정규화하지 않았다)
- 쿼리 Q 타입: `QProposal`·`QProposalChange`·`QProposalCitation`·`QRelationEvent`·`QTranscriptAnalysisRun` → `…Entity`. 바뀐 범위는 `proposal` 의 영속 Dao 여섯과 `MeetingAnalysisSourceQueryDaoImpl`(분석 도메인이 `QProposalChange`·`QTranscriptAnalysisRun` 을 조인) 하나다. 식별자 이름만 별칭으로 맞춰 쿼리 본문은 같다
- JPQL 의 엔티티 이름: `RelationEventJpaRepository.lastSequence`, `TranscriptAnalysisRunJpaRepository` 의 `findNoteIdById`·`nextCompletionOrder`·`findByIdForUpdate`·`findUnpublished`. 네이티브 `insertIfAbsent` 는 그대로(조건부 INSERT 는 영속 모듈에 유지)

## 조회 투영

| 전 (`core` `proposal/application/dto`) | 후 |
|---|---|
| `ProposalCitationRowProjection` (`@QueryProjection`, 포트가 돌려줌) | 어노테이션 없는 일반 `ProposalCitationRowProjection` + `persistence` 의 `ProposalCitationRow`(`@QueryProjection`, `toProjection()`) |
| `TranscriptAnalysisPublishBacklogProjection` (포트) | 일반 DTO + `TranscriptAnalysisPublishBacklogRow` |
| `TranscriptSnapshotSegment` (포트) | 일반 DTO + `TranscriptSnapshotSegmentRow` |
| `NoteTranscriptStateProjection` (포트) | 일반 DTO + `NoteTranscriptStateRow` |
| `CitedSegmentProjection`·`ProposalOriginProjection`·`ProposalChangeSummaryProjection`·`ProposalLastCitationProjection` (DAO 안에서만) | `git mv` 로 `persistence` 의 `…Row` (`CitedSegmentRow` 등) |

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

엔티티가 바뀌는 곳은 **`TranscriptAnalysisRun` 하나**다. 판·변경·인용·관계 사건·바퀴 응답은 넣기만 하고 바뀌지 않는다.

| 위치 | 전 | 후 |
|---|---|---|
| `ApplyTranscriptAnalysisRunHandler.invoke` | `run.complete(...)` 만, 커밋 때 변경 감지 | `complete` 뒤 `runRepository.save(run)`, **`TranscriptAnalysisRunCompletedEvent` 발행 앞**. 결과 조립(`findResult`)·이벤트는 반환값(`completed`) 사용 |
| `RejectTranscriptAnalysisRunHandler.invoke` | `run.reject(...)` 만 | 뒤에 `save` |
| `PublishTranscriptAnalysisRunService.invoke` | `run.publish(...)` 만 | 뒤에 `save` (이벤트는 그 앞에 발행하던 순서 그대로 — 동기 리스너가 `publishedAt` 을 읽지 않는다) |

- `claimUnpublished`(SKIP LOCKED)와 `findByIdForUpdate` 는 엔티티를 읽어 모델로 옮기고, 같은 트랜잭션의 `save` 가 같은 엔티티(영속 컨텍스트 1차 캐시)에서 `reflect` 한다. 행 잠금은 그대로다
- 테스트 준비 코드 중 변경 감지에 기댄 곳 둘에 `save` 를 더했다: `MeetingAnalysisRequestIT`(`reject`), `ReadMeetingAnalysisSourceHandlerIT`(`complete`)

변경 감지가 아니라서 그대로인 곳: `ApplyTranscriptAnalysisRunHandler` 의 판·인용 저장(새 행), `AppendRelationEventsService` 의 사건·바퀴 응답 저장(새 행), `StartTranscriptAnalysisRunHandler`(네이티브 `insertIfAbsent` 가 행을 넣고 `findById` 로 읽기만 한다).

## `save` 반환값을 쓰는 지점

- `ApplyTranscriptAnalysisRunHandler`: `saveChange` 반환값의 `id`(IDENTITY — flush 로 채워짐)를 판·인용의 `originChangeId` 로 쓴다(`checkNotNull(change.id)`, 기존 그대로). 넘긴 `ProposalChange` 에는 id 가 없다
- 같은 핸들러: `runRepository.save(run)` 의 반환값 `completed` 로 이벤트·결과를 만든다
- `RelationEventRepository.saveAll` 이 이제 저장된 사건 목록을 돌려준다(IDENTITY id 가 채워짐). 호출자(`AppendRelationEventsService`)는 넘긴 `applied` 를 이어 쓰고 id 는 읽지 않는다 — 반환값 사용처 없음
- `saveProposal`·`saveCitationIfAbsent` 반환값: 판은 호출자가 안 쓴다(전에도 같다), 인용은 Boolean 그대로
- 저장 뒤 그 인스턴스를 읽던 테스트 준비 코드: 없다(`Fixtures.proposals` 는 서비스를 거쳐 `ProposalViewerQueryDao` 로 읽는다). Spring Data 저장소를 직접 부르던 테스트는 `PublishTranscriptAnalysisRunServiceIT` 하나(`TranscriptAnalysisRunJpaRepository`) → `TranscriptAnalysisRunStore`(testFixtures)로 바꿨다. 단언은 같다

## 새 시험 (`ProposalRepositoryIT`, 5건, 새 Spring 컨텍스트 없음)

변경 저장 시 시퀀스 id 채움·넘긴 모델 불변 / 판 저장 시 id 채움·되읽은 값 동일 / 인용 중복 거부 / 관계 사건 id 채움·병합 출처 있음·없음 되읽기 / 종결·발행은 `save` 해야 반영(저장 안 하면 DB 불변).

## 증거

| 기준 | 결과 |
|---|---|
| 제안 관련 단위·통합·인수 테스트가 단언을 바꾸지 않고 기준선과 같다 | 기존 시험의 단언 변경 0. 준비 코드만 3곳(`MeetingAnalysisRequestIT`·`ReadMeetingAnalysisSourceHandlerIT` 에 `save`, `PublishTranscriptAnalysisRunServiceIT` 의 저장소 → `TranscriptAnalysisRunStore`) |
| 공용 계층에 proposal 의 JPA 매핑 선언이 없다 | `rg -l '^@(Entity|Embeddable|Converter|MappedSuperclass)' core/src/main/kotlin/com/heymoa/proposal` 결과 비어 있음. 영속 모듈에 일대일 대응(위 두 표). 예외 없음 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(4분 4초). 통합 컨텍스트가 `…Entity` JPQL·`ddl-auto: validate` 를 기동 때 검증 |
| 마이그레이션 변경 | 0개 |
| 계약 해시 | `contract.sh build` 후 기준(`base-contract.sha256`)과 맞댐: 차이 없음 (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 처리 시점 | `listeners.sh gen` 결과를 기준(`base-listeners.txt`)과 `diff`: 차이 없음 |
| 인벤토리 | 기준(`base-inventory.txt`)과 맞댐: 빠진 것 0, 늘어난 것은 테스트 지원 빈 6개뿐(`noteStore`·`transcriptAudioObjectStore`·`transcriptGapStore`·`transcriptSegmentStore`·`transcriptionSessionStore` 는 선행 이슈 것, 이 이슈는 `transcriptAnalysisRunStore` 하나). `beans (1276)` → `(1282)` |
| 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 **감소 0**. 전체 3038건 실패 0. 늘어난 것: 이 이슈 5건(`ProposalRepositoryIT`), 선행 이슈 것(`EndMeetingServiceIT` 1, `NoteRepositoryIT` 3, `NotificationRepositoryImplIT` 2, `TranscriptionSessionRepositoryIT` 2, `TranscriptGapRecorderTest` 1). 개명 2건은 APP-978 의 `TranscriptionPersistenceBehaviorIT` 그대로. 이 이슈가 지우거나 바꾼 이름은 없다 |


## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: 9줄 삭제(`proposal/domain/*` 아홉 파일), 추가 0
- `backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`·`presentation-infra-imports.txt`: 변화 없음(proposal 줄이 원래 없었다. `presentation-infra-imports.txt` 의 proposal 한 줄은 `TranscriptAnalysisPublishProperties` 로 이 이슈와 무관)

## 설계와 달라진 것

없습니다. 이슈 「하는 것」 세 항목을 그대로 했다. 이슈 문구와 실제를 맞춘 점이 둘이다.

- 일련 식별자(`RelationEvent`·`ProposalChange` IDENTITY)의 「채워지는 흐름 확인」은 새 시험과 기존 apply 통합 시험(변경 id → 판·인용 `originChangeId`)이 한다. 도메인 모델은 id 를 저장 전 null 로 두고 반환값에만 채운다
- 모델에 감사 시각을 싣지 않았다(위)

## 범위 판단

- 분석 도메인의 `MeetingAnalysisSourceQueryDaoImpl` 은 `proposal` 의 Q 타입을 조인하므로 Q 타입 이름만 이 이슈에서 고쳤다(범위 안: 제안 엔티티를 가리키는 참조)
- `AuditableEntity`(core)는 아직 안 가른 다른 도메인이 쓰므로 그대로. 이 묶음은 더 이상 쓰지 않는다

## 남은 위험 · 충돌 가능 파일

- 병렬 APP-983(분석 요청·검토본)·APP-997(워크스페이스·사용자)과 겹칠 수 있는 파일
  - `harness/rules/architecture.md`: 「엔티티는 스스로를 지킵니다」 첫 문장의 가른 애그리거트 목록과, 「명시 저장에서 지켜야 하는 것 셋」 바로 앞에 이 이슈가 더한 문단. 첫 문장은 같은 줄이라 합치기만 하면 된다
  - `src/test/resources/boundary/entity-declarations.txt`: 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답
  - `persistence/src/testFixtures/.../Fixtures.kt`: 이 이슈는 건드리지 않았다
  - `persistence/.../analysis/infra/persistence/MeetingAnalysisSourceQueryDaoImpl.kt`: 이 이슈가 `QProposalChange`·`QTranscriptAnalysisRun` import 를 `…Entity` 별칭으로 바꿨다. APP-983 이 같은 파일의 다른 Q 타입(`QDiarization…` 등)이나 import 블록을 고치면 import 줄에서 충돌할 수 있다
  - 다른 도메인 Dao 가 `QProposal…`/`QRelationEvent`/`QTranscriptAnalysisRun` 을 import 하는 곳은 위 한 곳뿐이다(`rg` 로 확인)
- 도메인 모델의 `save` 누락은 컴파일이 못 잡는다. 이 묶음에서 읽고 바꾸는 자리는 위 목록(run 종결·거절·발행)이 전부이고, 새로 run 을 바꾸는 서비스는 **바꾼 뒤 `save`, 동기 리스너가 읽으면 발행 앞**을 지켜야 한다
- `TranscriptAnalysisRunRepository.save` 는 행이 없으면 `requireNotNull` 로 실패한다(최초 INSERT 는 `saveIfAbsent`). 종결·거절·발행 흐름은 모두 먼저 `saveIfAbsent` 가 행을 만든 뒤다
- `AuditableJpaEntity` 와 `AuditableEntity` 두 벌이 I46 까지 공존한다
