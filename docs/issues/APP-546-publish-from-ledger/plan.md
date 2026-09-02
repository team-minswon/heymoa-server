# outbox 표 제거와 커밋 직후 발행 — 계약, 원장 스위퍼, kick, 지표 순

- 이슈: [APP-546](https://linear.app/minswon/issue/APP-546)
- spec: docs `docs/app-546/publish-from-ledger:projects/PRO-45-실시간-맥락-역할-경계-정리/spec/APP-546/spec.md` @ `433e570`
- 프로젝트 브랜치: `pro-45/실시간-맥락-역할-경계-정리 ← dev`
- APP 브랜치: `feat/app-546/publish-from-ledger` ← `pro-45/실시간-맥락-역할-경계-정리`
- 병합: APP → PRO 는 PR squash. 마지막 관문을 통과하고 docs 미러(노트 토픽 구간)가 먼저 올라간 뒤다. PRO → dev 는 프로젝트 끝에 rebase
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | docs `contracts/specs/asyncapi-web-server.yml`(main @ c678f0b)의 노트 토픽 구간은 `asyncapi.yml` 과 같아 `eventId` 가 9곳, `changeOrdinal` 이 정렬·식별 설명과 payload 에 있다. 둘을 빼는 것은 깨는 변경이지만 `contracts/README.md` 가 web 사본은 `openapi3` 만이라 적고 PRD 가 web 이 노트 토픽 명제 메시지를 아직 안 쓴다고 적는다. REST 는 안 바뀐다 — `published_at` 을 내는 응답이 없고 `TranscriptAnalysisRunResponse` 는 `findResult` 그대로다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 에 숫자가 없다. tick 주기와 배치 크기는 `application.yml` 의 `context-classification.outbox-relay.*` 심볼, 배포 겹침 없음은 `deploy/app/README.md` 의 `minimumHealthyPercent: 0`, Lettuce 타임아웃은 `spring.data.redis` 아래 설정이 없다는 사실이다. 셋 다 코드·설정에서 확인했다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | outbox 를 쓰는 곳은 `ApplyTranscriptAnalysisRunHandler`(save 둘), `RelayContextOutboxService`, `ContextOutboxEventRepository`·Impl·Jpa, `ContextOutboxEvent`, `ContextOutboxRelayScheduler` 여섯이고 테스트는 `RelayContextOutboxServiceIT`·`ApplyTranscriptAnalysisRunServiceIT`(노트 삭제 cascade 단언) 둘이다. `eventId`·`changeOrdinal` 은 `NoteTopicMessage`·`NoteTopicEventListener`(+`Test`·`FailureTest`)·`NoteTopicWebSocketDocsTest`·`AsyncApiContractTest`·`AsyncApiMessageCoverageTest`·`ContextCandidateDeliveryAcceptanceTest` 에 있다. 테스트 프로파일은 `outbox-relay.enabled: false` 라 kick 도 같이 꺼진다 — 아래 3단계가 그 설정을 바꾼다. `ContextCandidateSteps.중계한다` 호출 10곳이 kick 으로 대체된다. 마이그레이션 번호는 `origin/dev` 최댓값 V42, pro-45 에 V43 이라 V44 다. 엔티티는 `ddl-auto: validate` 라 컬럼과 같이 간다 |
| 되돌리기 | 복구 비용은 얼마인가 | V44 전에는 코드 revert 로 끝난다. V44 뒤에는 `context_outbox_events` 가 없어 옛 코드가 기동 뒤 첫 apply 에서 실패하므로, 되돌리려면 표를 다시 만드는 마이그레이션이 필요하다. `failure_code` 는 복원되지 않는다. spec 이 그 손실을 받아들였다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 프로덕션 outbox 의 미발행·격리 행 수는 배포 전에 사본에서 세기로 했다. 구현 순서와 코드 모양에 영향이 없어 착수를 막지 않는다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `asyncapi.yml` | 노트 토픽 두 payload 에 `eventId`·`changeOrdinal`, 설명에 outbox 정렬·식별·dedupe 줄 | 두 필드와 예시 삭제. 설명은 발행 순서(run 완료 순 → 변경 id 순 → run 메시지 마지막)와 식별자(명제 `(proposalId, revision)`, run `runId`)로 |
| `note/presentation/ws/dto/NoteTopicMessage.kt` | `ProposalChanged`·`TranscriptAnalysisRunApplied` 가 `eventId`(·`changeOrdinal`)를 든다 | 두 필드 삭제 |
| `contextclassification/application/dto/ProposalChangedEvent.kt` · `TranscriptAnalysisRunAppliedEvent.kt` | `eventId`(·`changeOrdinal`) | 삭제 |
| `note/presentation/ws/NoteTopicEventListener.kt` | 매퍼가 두 필드를 옮기고, 실패 로그가 `eventId` 를 남긴다 | 매핑 삭제. 로그 키는 명제 `proposalId`·`revision`, run `runId` |
| `src/main/resources/db/migration/V44__publish_from_ledger.sql` | (신규) | `transcript_analysis_runs.published_at` 과 발행 대기 부분 인덱스 추가, outbox run 행의 `published_at` 복사, `context_outbox_events` 삭제. 주석에 규칙과 되돌리기 |
| `contextclassification/domain/TranscriptAnalysisRun.kt` | `completedAt`·`rejectionReason` | `publishedAt` 추가. 표시는 UPDATE 쿼리로 하므로 도메인 메서드 없이 `protected set` 만 |
| `contextclassification/domain/ContextOutboxEvent.kt` · `application/ContextOutboxEventRepository.kt` · `infra/persistence/ContextOutboxEventJpaRepository.kt` · `ContextOutboxEventRepositoryImpl.kt` | outbox 엔티티와 저장소 | 삭제 |
| `contextclassification/application/TranscriptAnalysisRunRepository.kt` · `infra/persistence/TranscriptAnalysisRunRepositoryImpl.kt` · `TranscriptAnalysisRunJpaRepository.kt` | 저장·조회·락 | 발행 대기 run 집기(`PESSIMISTIC_WRITE` + `SKIP LOCKED` 힌트, `completed_at`·`id` 순, limit)와 표시(`@Modifying` JPQL `where id = :id and publishedAt is null`, 반환 행 수) 추가 |
| `contextclassification/application/ProposalQueryDao.kt` · `infra/persistence/ProposalQueryDaoImpl.kt` | `findChangesByIds` 등 | run 의 변경 id 를 `id` 순으로 주는 조회 추가 |
| `contextclassification/application/TranscriptAnalysisRunQueryDao.kt` · `Impl` | `findResult`·`findAppliedRanges` | 발행 대기 수와 가장 오래된 `completed_at` 을 한 쿼리로 주는 조회 추가(지표용) |
| `contextclassification/application/RelayContextOutboxService.kt` | outbox 행 단위로 투영·발행·표시 | `PublishTranscriptAnalysisRunService` 로 이름을 바꾸고 run 단위로: 변경 id 순 판 → run 구간 → 표시. 낼 것 없는 run 도 표시 |
| `contextclassification/application/ApplyTranscriptAnalysisRunHandler.kt` | 변경·run 마다 outbox 행 저장 | 저장 삭제. `run.complete` 뒤 같은 트랜잭션에서 완료 이벤트 발행 |
| `contextclassification/application/dto/TranscriptAnalysisRunCompletedEvent.kt` | (신규) | `noteId`·`runId`. kick 의 입력 |
| `contextclassification/infra/ContextOutboxRelayScheduler.kt` · `ContextOutboxRelayProperties.kt` | `@Scheduled` tick 하나 | `TranscriptAnalysisPublishScheduler`·`TranscriptAnalysisPublishProperties` 로 이름을 바꾸고, 같은 클래스에 `@TransactionalEventListener(AFTER_COMMIT)` 가 `taskScheduler` 빈에 스위퍼를 얹는 kick 을 둔다. `AtomicBoolean` 으로 합친다. 설정 키 `context-classification.outbox-relay.*` 는 그대로 |
| `contextclassification/application/TranscriptAnalysisMetrics.kt` | 타이머 둘 | 게이지 둘 추가. 생성자에 `TranscriptAnalysisRunQueryDao` |
| `src/main/resources/application.yml` | `outbox-relay` 주석이 tick 만 설명 | kick 도 같은 스위치라는 주석 |
| `src/test/resources/application.yml` | `outbox-relay.enabled: false` | `enabled: true`, `interval: PT1H`. tick 은 사실상 안 돌고 kick 은 산다 |
| `support/acceptance/ContextCandidateSteps.kt` | `중계한다()` 가 스위퍼를 직접 부른다 | `중계한다` 삭제. `후보를_적용한다` 가 그 run 의 `published_at` 이 찍힐 때까지 기다린 뒤 돌아온다 — 재연결 테스트가 "구독 전에 이미 나갔다" 를 전제로 하기 때문 |
| `acceptance/ContextCandidateDeliveryAcceptanceTest.kt` · `ContextCandidateRecoveryAcceptanceTest.kt` | `중계한다()` 10곳, dedupe 를 `eventId` 로 | 호출 삭제, dedupe 를 `(proposalId, revision)`·`runId` 로 |
| `contextclassification/application/RelayContextOutboxServiceIT.kt` | outbox 행을 릴레이해 이벤트 순서를 본다 | `PublishTranscriptAnalysisRunServiceIT` 로: `published_at` 을 비운 run 을 스위퍼가 순서대로 보내고 한 번만 표시하며, 낼 것 없는 run 도 표시한다 |
| `contextclassification/infra/TranscriptAnalysisPublishSchedulerIT.kt` | (신규) | apply 뒤 스위퍼를 부르지 않아도 `RecordingBrokerChannel` 에 두 메시지가 tick 주기보다 훨씬 짧은 대기로 온다 |
| `contextclassification/application/ApplyTranscriptAnalysisRunServiceIT.kt` | 노트 삭제 뒤 outbox 행이 사라지는지 본다 | outbox 단언 삭제. run 행이 사라지는 것으로 |
| `note/presentation/ws/NoteTopicEventListenerTest.kt` · `NoteTopicEventListenerFailureTest.kt` · `NoteTopicWebSocketDocsTest.kt` · `support/docs/asyncapi/AsyncApiContractTest.kt` · `AsyncApiMessageCoverageTest.kt` | `eventId`·`changeOrdinal` 을 만들거나 단언 | 필드 삭제. 계약 테스트의 `invalidEventId`·`invalidOrdinal` 케이스 삭제, 커버리지 테스트의 설명 문구와 required 목록 갱신 |

이름을 바꾸는 이유는 표가 없어진 뒤에도 클래스가 `Outbox` 를 말하면 없는 표를 가리키기 때문이다. 설정 키는 spec 대로 남긴다.

## 순서

### 1. 계약에서 `eventId`·`changeOrdinal` 제거

- 바꾸는 것: `asyncapi.yml`, `NoteTopicMessage`, 두 이벤트 DTO, `NoteTopicEventListener`(매핑·로그), `RelayContextOutboxService` 의 인자 전달, 그리고 그 필드를 단언하던 다섯 테스트와 인수 테스트의 dedupe. 스위퍼 구조는 아직 그대로다
- 검증: `npx --yes @asyncapi/cli validate asyncapi.yml` · `./gradlew test --tests 'com.heymoa.support.docs.asyncapi.*' --tests 'com.heymoa.note.presentation.ws.*' --tests 'com.heymoa.acceptance.ContextCandidate*'`
- 되돌리기: 이 커밋만 revert 하면 원상복구된다. 데이터가 없다

### 2. 원장 기반 스위퍼와 outbox 표 제거

- 바꾸는 것: V44, `TranscriptAnalysisRun.publishedAt`, run 저장소의 집기·표시 쿼리, `ProposalQueryDao` 의 run 별 변경 id 조회, `PublishTranscriptAnalysisRunService`(이름 변경 + run 단위 처리), `ApplyTranscriptAnalysisRunHandler` 의 outbox 저장 삭제, outbox 엔티티·저장소 삭제, `PublishTranscriptAnalysisRunServiceIT`, `ApplyTranscriptAnalysisRunServiceIT` 의 단언, `ContextCandidateSteps.중계한다` 가 새 서비스를 부르게. 이 단계까지는 tick 만 발행한다
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.*' --tests 'com.heymoa.acceptance.ContextCandidate*'`. IT 가 Flyway 로 V44 를 빈 DB 에 적용한다. 백필 SQL 은 V43 처럼 옛 outbox 행(발행·미발행·격리)을 넣은 로컬 DB 에서 한 번 돌려 결과를 눈으로 본다
- 되돌리기: 코드는 revert 로 돌아오지만 V44 가 적용된 DB 는 표가 없다. 배포 전에는 로컬 DB 뿐이라 비용이 없다

### 3. 커밋 직후 kick

- 바꾸는 것: `TranscriptAnalysisRunCompletedEvent`, `ApplyTranscriptAnalysisRunHandler` 의 발행, `TranscriptAnalysisPublishScheduler`(이름 변경 + AFTER_COMMIT 리스너 + `taskScheduler` 얹기 + 합치기 플래그), `TranscriptAnalysisPublishProperties` 이름, `application.yml` 주석, 테스트 프로파일 `enabled: true`·`interval: PT1H`, `ContextCandidateSteps` 의 `중계한다` 삭제와 `후보를_적용한다` 의 표시 대기, 인수 테스트 호출 삭제, `TranscriptAnalysisPublishSchedulerIT`
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.*' --tests 'com.heymoa.acceptance.ContextCandidate*'`. 스케줄러 IT 는 `RecordingBrokerChannel.awaitAtLeast` 로 두 메시지를 기다리고, 스위퍼 IT 는 kick 이 먼저 표시한 run 의 `published_at` 을 비운 뒤 스위퍼를 불러 재전송을 본다
- 되돌리기: 이 커밋만 revert 하면 2단계 상태(tick 만 발행)로 돌아간다

### 4. 발행 대기 지표

- 바꾸는 것: `TranscriptAnalysisRunQueryDao` 의 대기 수·최고령 조회, `TranscriptAnalysisMetrics` 의 게이지 둘. 스위퍼 IT 에 `Metrics.globalRegistry` 로 값을 읽는 단언 하나
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.*'`
- 되돌리기: 이 커밋만 revert 하면 된다

## 마지막 관문

4단계까지 끝난 뒤 한 번에 돌린다.

```bash
./gradlew spotlessCheck build
./gradlew clean openapi3
npx --yes @asyncapi/cli validate asyncapi.yml
```

`clean openapi3` 은 REST 가 안 바뀌었음을 확인하는 용도다 — 생성물에 diff 가 없어야 한다. 통과하면 PR 을 열고, docs 미러(`contracts/specs/asyncapi-web-server.yml` 노트 토픽 구간)를 사람이 별도 브랜치로 먼저 올린 뒤 squash 한다. CI 가 PR 에서 `spotlessCheck build` 를 돌지만 asyncapi 검증은 CI 에 없어 여기서만 걸린다.

## 안 하는 것

- Valkey 명령 타임아웃 설정. 노트 토픽 전체의 문제라 이 이슈가 아니다. 이슈 없음
- `context-classification.outbox-relay.*` 설정 키와 `PostgresAdvisoryRelayLease` 이름 변경. spec 이 남기기로 했다
- REAFFIRM 메시지. 판이 없어 낼 것이 없다
- `published_at` 을 REST 응답에 내는 것. 읽는 소비자가 없다
- 프로덕션 outbox 행 수 세기. 배포 전 사본에서 한다
