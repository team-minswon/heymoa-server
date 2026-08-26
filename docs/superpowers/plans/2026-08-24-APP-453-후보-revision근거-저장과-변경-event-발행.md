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
| `src/main/resources/db/migration/V30__context_classification_store.sql` | 신규 | run, candidate, revision, evidence, anchor, drop, resolution, resolution result, outbox 테이블과 FK/unique/index 추가 |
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
- Create: `src/main/resources/db/migration/V30__context_classification_store.sql`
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

---

## 2026-08-26 — 병합 전 검토로 드러난 것과 그 수정

`codex exec review --base dev`와 규칙별 실측(도메인 분할·로깅·DB·계약)에서 나온 것을 이
브랜치 몫만 정리한다. **outbox decoder·relay 계열은 APP-459 에서 생긴 파일이라 그쪽 계획에
적는다.**

### P2 — 병합을 막던 둘

**① 없는 노트 apply 가 404 대신 500 을 냈다** — `StartContextClassificationRunHandler`

`repository.insertInProgress()` 가 노트 존재 확인보다 **먼저** 돌았다. 존재하지 않는 13자리
`noteId` 로 apply 하면 `context_classification_runs.note_id` FK 를 먼저 위반해
`DataIntegrityViolationException` → 500 이 나갔다.

**계약이 거짓말을 하고 있었다.** DocsTest 에 `없는 note의 snapshot apply는 404를 응답한다` 가
있고 계약에도 `NOTE_NOT_FOUND` 404 가 실려 있었지만, 그 테스트는 `applyService` 를 목해서
컨트롤러만 본다. 실제 경로는 거기까지 못 갔다.

수정: `noteRepository.findById(noteId) ?: throw NoteNotFoundException()` 를 insert **앞**에
둔다. 락은 잡지 않는다 — 본문의 `ApplyContextClassificationRunHandler` 가 따로 잡고, 그
분리는 원래 의도(락 대기 시간을 따로 재기)라 유지한다.

**② 중복 의미 규칙이 쓰기·읽기 두 벌이었다** — `ContextApplyValidator` ↔ (459)`ContextOperationOutboxDecoder`

"RESOLVE 결과에 같은 kind + 같은 NFC content 가 둘 있으면 안 된다"를 쓰기 경로와 읽기 경로가
**각자 구현**했고, 쓰기만 통과시켰다. 그러면 원장에는 들어가는데 outbox 는 영구 격리되어
후보 변경 이벤트가 영영 안 나간다.

근인은 **도메인 규칙이 `application/` 에 살고 있다**는 것이다. `domain/` 에 파일이 둘뿐이고
불변식을 쥔 것들(`ContextApplyValidator`·`ContextSnapshotRangeValidator`·`ContextSnapshotKeyCalculator`
와 459 의 codec·decoder)이 전부 `application/` 에 있다. 규칙이 한 벌이었으면 둘이 같은 것을
불렀을 자리다.

수정: `domain/ContextCandidateSemanticKey` 를 만들고 쓰기 경로가 그것을 부른다. 읽기 경로는
APP-459 에서 같은 것을 부르게 바꾼다.

### 관측성

`contextclassification` 의 application 파일에 로그문이 **둘**뿐이었다. 채운 것은 규칙이
INFO 대상으로 명시한 "상태 전이"에 해당하는 자리다.

| 어디 | 무엇 | 왜 |
|---|---|---|
| `StartContextClassificationRunHandler` | run 접수 INFO (`noteId`·`runKey`·`runId`·`status`) | 규칙의 "분석 접수"에 해당한다 |
| `RejectContextClassificationRunHandler` | terminal 거절 WARN (`noteId`·`runKey`·`rejection`·`httpStatus`·`errorCode`) | 거절은 ai 가 재시도할지 포기할지를 가르는 지점인데, `GlobalExceptionHandler` 는 `BaseException[ContextTerminalReplayException]: null` 만 남겨 **어느 노트인지 알 수 없었다** |
| `ContextOutboxRelayScheduler` | 예외 경계 ERROR (`batchSize`) | 안 잡으면 Spring 이 문맥 없는 ERROR 한 줄만 남기고 다음 tick 으로 넘어간다. 5초 주기라 같은 줄이 쌓인다 |

### 경로 이름

| 전 | 후 |
|---|---|
| `/internal/v1/notes/{noteId}/context-classification/snapshot` | `/internal/v1/notes/{noteId}/classification-snapshot` |
| `/internal/v1/notes/{noteId}/context-classification/runs/{runKey}` | `/internal/v1/notes/{noteId}/classification-runs/{runKey}` |

중간 세그먼트 `context-classification` 이 **리소스가 아니라 프로세스 이름**이었다. 기존 46경로
중 중간에 프로세스가 낀 것은 이것뿐이었고, 나머지는 전부 리소스(`workspaces/projects`,
`notes/analyses`)다. 그리고 `/internal/v1/notes/{noteId}/context`(agentcontext, ai 채팅 문맥)와
이름 공간이 겹쳐 층이 안 보였다.

`SecurityConfig` 가 `securityMatcher("/internal/**")` prefix 매칭이라 인증 경계는 안 움직인다.

### `runKey` 를 TSID 로

rule `api-contract` 이 "URL path 에 나가는 식별자는 TSID 13자"인데 `runKey` 만
`^[A-Za-z0-9_-]{1,64}$` 였다.

| 자리 | 전 | 후 |
|---|---|---|
| `InternalContextClassificationController` `@Pattern` | `^[A-Za-z0-9_-]{1,64}$` | `^[0-9A-HJKMNP-TV-Z]{13}$` |
| `StartContextClassificationRunHandler.RUN_KEY` | 같음 | 같음 |
| 계약 `RunKey` 스키마 | `minLength 1 / maxLength 64` | `13 / 13` |
| `V31` `run_key`·`source_run_key` | `VARCHAR(64)` | `VARCHAR(13)` |

#### 강제하는 자리는 셋이다

같은 pattern 을 세 층이 각각 지킨다. 하나만 두면 나머지 층으로 들어오는 경로가 열린다.

| 층 | 어디 | 무엇을 막나 |
|---|---|---|
| HTTP | `InternalContextClassificationController.TSID` (`@Pattern`) | 잘못된 키를 **400** 으로 끊는다. 컨트롤러 진입 전이다 |
| 애플리케이션 | `StartContextClassificationRunHandler.RUN_KEY` | run insert **앞**이라 잘못된 키로 원장에 행이 안 생긴다. 컨트롤러를 안 거치는 호출(테스트·내부)도 막는다 |
| 저장 | `V31` `run_key VARCHAR(13)` · `source_run_key VARCHAR(13)` | 위 둘을 뚫고 온 값이 있으면 DB 가 거절한다 |

계약 스키마(`context-classification-schemas.yml` 의 `RunKey`)는 이 셋을 문서에 비추는 자리다.
`Tsid` 스키마와 같은 pattern 이지만 **별도 이름으로 둔다** — `runKey` 는 ai 가 만드는 멱등 키라
server 가 발급하는 TSID 와 출처가 다르고, 나중에 한쪽만 바뀔 수 있다.

#### 문자 집합을 조심할 것

Crockford base32 에서 `I`·`L`·`O`·`U` 를 뺀 32자다. 옮겨 적을 때 헷갈리는 글자를 뺀 것이라
**니모닉을 13자로 잘라 쓰는 방식이 통하지 않는다.** 이 작업에서 실제로 `RUN`(U), `VALID`(I·L),
`DELETE`(L), `NOTE`(O) 가 전부 걸렸다. 테스트는 `TSID.Factory.getTsid().toString()` 로 만든다.

#### 되돌리는 비용

pattern 세 자리와 컬럼 폭 두 자리만 넓히면 된다. **저장된 값은 그대로 두어도 넓은 형식에
포함되므로 데이터 마이그레이션이 필요 없다.**

**`V31` 을 새 마이그레이션 없이 제자리에서 고쳤다.** 이 스택은 아직 병합·배포 전이라 Flyway
체크섬이 굳지 않았고, 폭만 줄이는 `ALTER` 를 영구히 남길 이유가 없다. **대신 이 브랜치를
받은 로컬 DB 는 체크섬 충돌이 나므로 스키마를 지우고 다시 올려야 한다.**

⚠️ **`runKey` 는 heymoa-ai 가 만들어 보내는 값이다.** server 만 바꾸면 기존 형식의 키가 400 으로
튕긴다. 배포 순서를 맞춰야 한다.

## 안 한 것

- **relay 의 N+1 과 로깅** — 그 코드는 APP-459 에서 생긴다. 거기서 처리한다
- **`ApiTest` 층 보강** — P2 ① 이 빠져나간 구멍이다. 지금 `DocsTest`(목으로 컨트롤러만)와
  `IT`(서비스 레벨) 사이가 비어 있어 **컨트롤러부터 DB 까지 관통하는 단일 엔드포인트 검증이
  없다.** 이 브랜치를 더 키우지 않으려고 미뤘다 — 별도 이슈 자리다
- **커버리지 리포트로 거절 경로 확인** — `koverXmlReport` 를 안 돌렸다
