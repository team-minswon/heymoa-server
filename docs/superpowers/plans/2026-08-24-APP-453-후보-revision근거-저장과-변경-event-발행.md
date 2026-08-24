# APP-453 후보 revision·근거 저장과 변경 event 발행 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use `superpowers:test-driven-development` and execute each task in order. Do not dispatch subagents for this plan.

**Goal:** heymoa-ai의 분류 snapshot과 apply 결과를 멱등하게 저장하고, 커밋된 의미 변화만 outbox event로 relay하며, 불명확한 PUT 결과를 recovery GET으로 회수할 수 있게 합니다.

**Architecture:** `contextclassification` 도메인을 새로 만들고 snapshot 조회는 `REPEATABLE_READ` 읽기 트랜잭션 하나로 구성합니다. apply는 별도 handler의 tx1이 `IN_PROGRESS` run을 먼저 커밋한 뒤, Note 행과 runKey 행 순서로 잠그는 apply 트랜잭션이 후보 ledger와 outbox를 원자적으로 저장합니다. relay scheduler는 커밋된 outbox 행만 `ApplicationEventPublisher`로 발행하고 성공한 행의 `publishedAt`만 갱신합니다.

**Tech Stack:** Kotlin 2.3, Java 21, Spring Boot 3.5, Spring Data JPA, PostgreSQL, Flyway, Querydsl 7, Jackson, `io.github.erdtman:java-json-canonicalization:1.1`, Spring REST Docs, Testcontainers, JUnit 5, MockK

**Spec:** docs PR #18 `projects/PRO-33-회의-중-맥락-연결/spec/APP-453/spec.md`와 `docs/` 보조 문서 @ `6bd103970849dc5fa83f72f3e4220fd4a0563323` (spec PR 미머지)

- 이슈: [APP-453](https://linear.app/minswon/issue/APP-453)
- AI 계약: heymoa-ai PR #119 @ `a67ed3e8598ca2e519ed0930fe771ce186fbc5bf`
- 프로젝트 브랜치: `project/pro-33-realtime-meeting-context` ← `dev`
- APP 브랜치: `feature/app-453/candidate-store-publish` ← `feature/app-451-live-input-boundary` @ `1937765d7c8dd5181d49322e5e3e65797f706326`
- 인계 범위: 별도 로컬 worktree/branch의 working tree 변경과 로컬 검증까지만 진행합니다. commit, push,
  PR 생성, merge는 하지 않습니다.
- 검증: `./gradlew spotlessCheck build`

## Global Constraints

- APP-451 worktree와 server PR #156을 수정하지 않습니다.
- `runKey`는 `^[A-Za-z0-9_-]{1,64}$`만 검증하고 파싱·정규화 없이 exact compare합니다.
- `payloadHash` v1은 root body 전체에서 `payloadHash`만 제외하고 모든 object key와 string value를 NFC 정규화한 뒤 RFC 8785 JCS UTF-8 bytes의 SHA-256 lower-case hex로 계산합니다.
- golden SHA는 `f4e08e867e829eef2f1d3af96331f82ac3dc32bce0028ead3c6552a96c8f9a60`입니다.
- 원문 중복 key, NFC 후 key 충돌, non-finite number, JavaScript safe integer 범위 밖 정수, UTC millisecond 형식이 아닌 timestamp는 바인딩 전에 fail-closed합니다.
- snapshot은 단일 `REPEATABLE_READ` 읽기 트랜잭션으로 batch, 직전 연속 context window, 후보 head, 회의 상태를 조립합니다. 여러 `READ_COMMITTED` SELECT를 조합하지 않습니다.
- context window 상한은 segment 40건과 NFC 후 code point 20,000이며 v1 상수입니다.
- apply 트랜잭션의 전역 락 순서는 Note 행 → runKey 행입니다. runKey를 잠근 뒤 Note를 요구하는 경로를 만들지 않습니다.
- `CREATE`, `AMEND`, `CORRECT`, `RETRACT`, `RESOLVE`, `REAFFIRM` 여섯 delta만 받습니다.
- `REAFFIRM`은 현재 head revision에 신규 evidence만 추가하고 revision, outbox, `aiSemanticRevisionCount`를 늘리지 않습니다.
- candidate ledger, run terminal 결과, drop 감사, resolution, outbox는 하나의 apply 트랜잭션입니다. 거절 시 business row는 0건입니다.
- FFmpeg 8.1.2의 `FlacEncoderIT` 홀수 1바이트 exit 69는 부모에서도 재현되는 기준선 실패입니다. APP-453에서 수정, skip, 조건부 비활성화, expectation 완화로 숨기지 않습니다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | docs PR #18의 spec, OpenAPI 제안, payload golden을 모두 `6bd1039`에서 읽었고 AI PR #119의 fixture와 SHA·canonical bytes·invalid reason 집합이 byte-for-byte 같습니다. APP-451의 기존 두 조회 API는 그대로 둡니다. |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | segment 40건·20,000 code point는 계약 상수이고, 2,045자 최장 발화는 spec이 표본 1건 하한으로만 명시합니다. 새 처리량 수치를 계획에 추가하지 않습니다. |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 호출자는 AI PR #119의 apply schema/fixture입니다. server에서는 새 `contextclassification` 도메인, Note·TranscriptSegment 읽기, `AppErrorType`, DocsTest/OpenAPI가 영향받습니다. APP-459/458/460 소비자는 만들지 않습니다. |
| 되돌리기 | 복구 비용은 얼마인가 | V30은 새 테이블만 추가하고 기존 행을 덮지 않습니다. 코드 revert 후 테이블을 남겨도 기존 기능에는 영향이 없고, 운영 데이터가 생긴 뒤 drop하려면 별도 forward migration이 필요합니다. |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | APP-451 PR #156이 부모에 병합되지 않은 상태는 stacked base `1937765`로 해결했습니다. 사용자 인계가 exact docs/AI SHA, branch/base, 구현 순서와 기준선 실패 처리까지 확정했습니다. |

## 무엇을 건드리나

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `build.gradle.kts` | Jackson만 있고 RFC 8785 구현이 없음 | `java-json-canonicalization:1.1` 의존성 추가 |
| `src/main/resources/db/migration/V31__context_classification_store.sql` | 신규 | run, candidate, revision, evidence, anchor, drop, resolution, resolution result, outbox 테이블과 FK/unique/index 추가 |
| `src/main/kotlin/com/heymoa/contextclassification/domain/*.kt` | 신규 도메인 | candidate ledger와 run/outbox 엔티티·enum·불변식 |
| `src/main/kotlin/com/heymoa/contextclassification/application/dto/*.kt` | 신규 | snapshot projection, apply command/result, 6 delta, relay event DTO |
| `src/main/kotlin/com/heymoa/contextclassification/application/*.kt` | 신규 | snapshot 조회, tx1, apply, recovery, relay 유스케이스와 repository/query port |
| `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/*.kt` | 신규 | Spring Data/Querydsl 구현, native `ON CONFLICT DO NOTHING`, 비관적 락 조회 |
| `src/main/kotlin/com/heymoa/contextclassification/infra/ContextOutboxRelayScheduler.kt` | 신규 | 미발행 outbox relay scheduler |
| `src/main/kotlin/com/heymoa/contextclassification/presentation/api/*.kt` | 신규 | snapshot GET, apply PUT, recovery GET controller |
| `src/main/kotlin/com/heymoa/contextclassification/presentation/api/dto/*.kt` | 신규 | 외부 요청·응답 DTO와 raw JSON codec |
| `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt` | context 오류 없음 | 422/409/404 전용 오류 6개 추가 |
| `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt` | context 예외 매핑 없음 | 전용 예외를 `AppErrorType`으로 매핑 |
| `src/test/resources/contracts/payload-hash-v1.yml` | 신규 | AI PR #119 @ `a67ed3e` fixture의 exact 사본 |
| `src/test/kotlin/com/heymoa/contextclassification/**/*.kt` | 신규 | 아래 TDD 단계별 단위·PostgreSQL 통합·DocsTest |

## 순서

### 1. Snapshot consistent read

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/GetContextClassificationSnapshotService.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/ContextClassificationQueryDao.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/dto/ContextClassificationSnapshot.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/ContextClassificationQueryDaoImpl.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/GetContextClassificationSnapshotServiceIT.kt`

**Interfaces:** `operator fun invoke(noteId: String, afterSequence: Long, toSequence: Long, contextFromSequence: Long?): ContextClassificationSnapshot`; 서비스는 `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)`입니다.

- [ ] batch와 context window 사이의 sequence gap, 40건 초과, NFC code point 20,000 초과가 `ContextSnapshotRangeInvalidException`으로 실패하는 테스트를 먼저 작성합니다.
- [ ] 후보 head가 동시에 바뀌는 PostgreSQL 경합 테스트에서 응답이 변경 전 또는 변경 후 한 view만 포함하고 혼합 view를 만들지 않는지 확인합니다.
- [ ] `snapshotKey` material에 batch/context/head/meetingEnded/boundarySequence를 포함하고 maxSequence, 후속 segment, speakerLabel은 제외하는 결정적 SHA-256 테스트를 작성합니다.
- [ ] 실패 확인: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.GetContextClassificationSnapshotServiceIT'`
- [ ] 최소 구현 후 같은 명령을 통과시킵니다.
- [ ] 되돌리기: 이 단계 파일만 제거하면 부모의 APP-451 조회 계약은 그대로입니다.

### 2. Kotlin payloadHash v1 golden

**Files:**
- Modify: `build.gradle.kts`
- Create: `src/main/kotlin/com/heymoa/contextclassification/presentation/api/dto/ApplyRunPayloadCodec.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/presentation/api/dto/ApplyRunPayloadCodecTest.kt`

**Interfaces:** `fun decode(rawJson: String): DecodedApplyRunPayload`, 결과는 DTO와 server 재계산 hash를 함께 반환합니다.

- [ ] `payloadHash` 제외, key/string NFC, canonical UTF-8 hex와 golden SHA를 exact 비교하는 실패 테스트를 먼저 작성합니다.
- [ ] 원문 duplicate key, NFC key collision, Infinity, `9007199254740993`, sub-millisecond timestamp를 각각 fail-closed하는 테스트를 작성합니다.
- [ ] strict Jackson parse → NFC tree 변환 → root `payloadHash` 제거 → JCS → SHA-256 순서로 최소 구현합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.presentation.api.dto.ApplyRunPayloadCodecTest'`
- [ ] 되돌리기: codec와 의존성만 제거하면 영속 상태는 남지 않습니다.

### 3. tx1 `IN_PROGRESS` run ledger

**Files:**
- Create: `src/main/resources/db/migration/V31__context_classification_store.sql`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextClassificationRun.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/ContextClassificationRunRepository.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/StartContextClassificationRunHandler.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/ContextClassificationRunJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/ContextClassificationRunRepositoryImpl.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/StartContextClassificationRunHandlerIT.kt`

**Interfaces:** `@Transactional(propagation = REQUIRES_NEW) operator fun invoke(noteId: String, runKey: String, payloadHash: String): StartRunResult`.

- [ ] 첫 호출이 별도 커밋된 `IN_PROGRESS`를 만들고, 같은 key/hash는 같은 행을 돌려주며, note/hash mismatch는 기존 행을 바꾸지 않고 409 예외가 되는 테스트를 작성합니다.
- [ ] native `INSERT ... ON CONFLICT (run_key) DO NOTHING`과 exact select를 구현합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.StartContextClassificationRunHandlerIT'`
- [ ] 되돌리기: 코드 revert는 가능하며 배포 후 테이블 제거는 별도 forward migration으로만 합니다.

### 4. Note → runKey lock apply 골격

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/ApplyContextClassificationRunService.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/ApplyContextClassificationRunHandler.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/exception/ContextClassificationExceptions.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt`
- Modify: `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/ApplyContextClassificationRunLockIT.kt`

**Interfaces:** Service는 tx1 handler를 부른 뒤 apply handler를 부르고, apply handler만 `@Transactional`입니다. apply handler는 `NoteRepository.findByIdForUpdate(noteId)` 다음 `ContextClassificationRunRepository.findByRunKeyForUpdate(runKey)`를 호출합니다.

- [ ] 두 락의 호출 순서, 종료 경합의 정상 적용/`REJECTED_STALE`, terminal replay를 테스트합니다.
- [ ] stale/invalid terminal은 run에 저장하되 business repository 호출이 0회인지 검증합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.ApplyContextClassificationRunLockIT'`
- [ ] 되돌리기: 이 단계는 아직 candidate business row를 만들지 않습니다.

### 5. 여섯 delta 저장

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextCandidate.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextCandidateRevision.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextCandidateEvidence.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextCandidateAnchor.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextResolution.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextResolutionResult.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextRunDrop.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/dto/ApplyContextClassificationCommand.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/ContextClassificationStore.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/ContextClassificationStoreImpl.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/ApplyContextClassificationDeltasIT.kt`

**Interfaces:** sealed `ClassificationDelta`는 `Create`, `Amend`, `Correct`, `Retract`, `Resolve`, `Reaffirm`만 허용하며 각 subtype은 `outputOrdinal`과 계약별 evidence/context anchor 제약을 가집니다.

- [ ] CREATE/AMEND/CORRECT/RETRACT/RESOLVE를 각각 적용해 revision, evidence, anchor, resolution 관계와 `expectedTargetRevision` CAS가 맞는 실패 테스트를 작성합니다.
- [ ] CLOSED_TARGET drop, empty output, all drop, partial drop의 `APPLIED`/`REJECTED_OUTPUT`/`PARTIAL_RECORDED` 결과와 drop 감사 행을 테스트합니다.
- [ ] evidence line이 batch이고 context anchor line이 window인지, rendered hash/offset/segment provenance가 snapshot과 일치하는지 검증합니다.
- [ ] 최소 엔티티와 store를 구현하고 검증합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.ApplyContextClassificationDeltasIT'`
- [ ] 되돌리기: 이 커밋 revert 시 새 business table만 미사용 상태로 남습니다.

### 6. REAFFIRM evidence-only

**Files:**
- Modify: `src/main/kotlin/com/heymoa/contextclassification/application/ApplyContextClassificationRunHandler.kt`
- Modify: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextCandidate.kt`
- Modify: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextCandidateEvidence.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/ReaffirmContextCandidateIT.kt`

- [ ] 신규 evidence만 `(candidate_revision_id, segment_id, evidence_role)`로 추가되고 `lastEvidenceSequence`만 전진하는 테스트를 먼저 작성합니다.
- [ ] 같은 evidence 재전송은 완전 no-op이고, 닫힌 후보 REAFFIRM은 stale/invalid 규칙에 따라 거절되는지 테스트합니다.
- [ ] revision 수, outbox 수, `aiSemanticRevisionCount`가 변하지 않도록 구현합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.ReaffirmContextCandidateIT'`
- [ ] 되돌리기: 이 커밋만 revert하면 REAFFIRM 경로가 다시 미지원 상태가 됩니다.

### 7. Atomic ledger/outbox

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/domain/ContextOutboxEvent.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/ContextOutboxRepository.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/ContextOutboxJpaRepository.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/persistence/ContextOutboxRepositoryImpl.kt`
- Modify: `src/main/kotlin/com/heymoa/contextclassification/application/ApplyContextClassificationRunHandler.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/ContextClassificationAtomicityIT.kt`

- [ ] 의미 변경 CREATE/AMEND/CORRECT/RETRACT/RESOLVE 결과 후보에만 불변 outbox가 생기고 REAFFIRM에는 생기지 않는 테스트를 작성합니다.
- [ ] candidate 저장 뒤 강제 예외를 발생시켜 candidate/revision/evidence/resolution/drop/outbox가 전부 rollback되고 tx1 run만 `IN_PROGRESS`로 남는지 검증합니다.
- [ ] terminal 응답의 HTTP status/code/body replay material을 run에 저장하고 같은 key/hash 재전송에서 행 수가 불변인지 검증합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.ContextClassificationAtomicityIT'`
- [ ] 되돌리기: outbox 소비자가 없으므로 코드 revert 후 미발행 행은 보존해 후속 복구할 수 있습니다.

### 8. Scheduler relay

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/RelayContextOutboxService.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/dto/ContextCandidateChangedEvent.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/infra/ContextOutboxRelayScheduler.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/RelayContextOutboxServiceIT.kt`

**Interfaces:** `operator fun invoke(limit: Int)`는 `publishedAt IS NULL` 행을 `occurredAt, id` 순으로 잠그고, `ApplicationEventPublisher.publishEvent` 성공 뒤에만 `publishedAt`을 기록합니다.

- [ ] 발행 성공은 같은 outbox를 다시 선택하지 않고, 발행 예외는 저장된 candidate를 되돌리지 않으며 다음 호출에서 같은 outbox id를 재발행하는 테스트를 작성합니다.
- [ ] 새 broker나 소비자 없이 scheduler fixed delay와 batch limit 기본값만 추가합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.RelayContextOutboxServiceIT'`
- [ ] 되돌리기: scheduler만 끄면 outbox 행은 유실 없이 쌓입니다.

### 9. Recovery GET

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/GetContextClassificationRunService.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/application/dto/ContextClassificationRunResult.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/application/GetContextClassificationRunServiceIT.kt`

- [ ] 없는 행은 404 `CONTEXT_RUN_NOT_FOUND`, tx1 행은 200 `IN_PROGRESS`, terminal은 저장된 결과를 결정적으로 반환하는 테스트를 작성합니다.
- [ ] recovery 조회가 runKey 행만 읽고 Note 락을 요구하지 않는 구조로 구현합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.application.GetContextClassificationRunServiceIT'`
- [ ] 되돌리기: GET 제거는 저장 경로에 영향을 주지 않습니다.

### 10. 내부 API와 DocsTest/openapi3

**Files:**
- Create: `src/main/kotlin/com/heymoa/contextclassification/presentation/api/InternalContextClassificationController.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/presentation/api/dto/ContextClassificationSnapshotResponse.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/presentation/api/dto/ApplyRunRequest.kt`
- Create: `src/main/kotlin/com/heymoa/contextclassification/presentation/api/dto/ContextClassificationRunResponse.kt`
- Create: `src/test/kotlin/com/heymoa/contextclassification/presentation/api/InternalContextClassificationControllerDocsTest.kt`
- Modify: `src/test/kotlin/com/heymoa/support/docs/DocsFixtures.kt`

- [ ] snapshot GET, apply PUT, recovery GET의 성공과 계약상 404/409/422를 DocsTest로 먼저 작성합니다.
- [ ] `runKey` pattern, 13자리 TSID, SHA-256, UTC millisecond timestamp, 6 delta discriminator, enum/길이/숫자 제약을 descriptor에 고정합니다.
- [ ] controller가 raw PUT body를 codec에 넘겨 strict parse/hash 검증 후 service를 호출하도록 구현합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.presentation.api.InternalContextClassificationControllerDocsTest'`
- [ ] 계약 생성: `rtk ./gradlew clean openapi3`
- [ ] 생성된 `build/api-spec/openapi3.yml`에서 새 path 2개/operation 3개와 오류 example을 확인하고 build 산출물은 커밋하지 않습니다.
- [ ] 되돌리기: controller/DTO/DocsTest를 함께 revert하면 공개된 내부 API가 제거됩니다.

### 11. AI fixture 통합 테스트

**Files:**
- Create: `src/test/resources/contracts/payload-hash-v1.yml`
- Create: `src/test/kotlin/com/heymoa/contextclassification/contract/AiPayloadHashFixtureContractTest.kt`

- [ ] AI PR #119 @ `a67ed3e`의 fixture exact bytes를 test resource에 넣고 schemaVersion/algorithm/canonicalization/excluded field/timestamp format을 읽는 계약 테스트를 작성합니다.
- [ ] valid vector는 canonical JSON·UTF-8 hex·SHA를 server codec과 대조하고 invalid 5종은 각각 같은 reason으로 거절되는지 검증합니다.
- [ ] 검증: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.contract.AiPayloadHashFixtureContractTest'`
- [ ] fixture 변경은 docs PR #18 및 AI PR #119와 함께 갱신해야 한다는 출처 주석을 테스트에 남깁니다.
- [ ] 되돌리기: 테스트 fixture만 제거되며 런타임에는 영향이 없습니다.

### 12. 단계 통합과 로컬 검증

- [ ] contextclassification 전체: `rtk ./gradlew test --tests 'com.heymoa.contextclassification.*'`
- [ ] APP-451 호환성: `rtk ./gradlew test --tests 'com.heymoa.agentcontext.*'`
- [ ] FFmpeg 기준선은 별도 실행해 exit 69를 기록하되 테스트를 변경하지 않습니다: `rtk ./gradlew test --tests 'com.heymoa.diarization.infra.ffmpeg.FlacEncoderIT'`
- [ ] 변경 파일 검사: `rtk git status --short`와 `rtk git diff --check`
- [ ] 변경은 commit하지 않고 APP-453 worktree의 working tree에 유지합니다.

## 마지막 관문

1. `rtk ./gradlew clean openapi3`
2. `rtk ./gradlew spotlessCheck build`
3. 부모 기준선과 동일한 `FlacEncoderIT` 홀수 1바이트 exit 69만 남으면 별도 기준선 실패로 PR Verification/Notes에 정확히 기록합니다. 다른 실패는 APP-453 회귀로 간주하고 고칩니다.
4. commit, rebase, push, PR 생성, merge 없이 로컬 working tree 상태와 검증 결과만 보고합니다.

CI가 잠정 중단되어 로컬 `./gradlew spotlessCheck build`가 유일한 자동화 게이트입니다.

## 안 하는 것

- APP-451의 조회 계약과 PR #156 수정
- 후보 화면 조회·실시간 전달(APP-459)
- 회의 종료 후 전체 재분류(APP-458)
- 후보 분류기 자체(APP-452)
- outbox 소비자(APP-458·459·460)
- 새 broker, 알림 채널, lease 도입
- speakerLabel을 snapshot/material에 추가
- FFmpeg 8.1.2 `FlacEncoderIT` 기준선 실패 수정 또는 은폐
