# apply 계약 축소 — 여기는 순서에 관한 문서다

- 이슈: [APP-543](https://linear.app/minswon/issue/APP-543)
- spec: docs `docs/app-543/apply-contract-slim:projects/PRO-33-회의-중-맥락-연결/spec/APP-543/spec.md` @ `c3cd74a`
  <!-- 프로젝트가 PRO-45 로 옮겨졌지만 spec 파일은 아직 PRO-33 폴더에 있다. project-docs 단계가 옮긴다 -->
- 프로젝트 브랜치: `pro-45/실시간-맥락-역할-경계-정리` ← `dev` (`f325db7e` 에서 새로 땄다)
- APP 브랜치: `feat/app-543/apply-contract-slim` ← `pro-45/실시간-맥락-역할-경계-정리`
- 병합: APP → PRO 는 squash(PR base 를 PRO 브랜치로), PRO → dev 는 rebase. 각각 `./gradlew spotlessCheck build` 를 통과한 뒤. 계약을 바꾸므로 docs 미러(openapi·asyncapi)가 구현 PR 보다 먼저 올라간다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 바꾸는 계약은 전부 server 가 원본이다 — apply·run·스냅샷·피드(openapi3-server.yml 은 DocsTest 생성물), 노트 토픽(asyncapi.yml). server → ai 분석 요청의 `AnalysisCandidateLedger`(`CreateAnalysisApiRequest`) 는 ai 가 원본인 openapi3-ai.yml 을 따르므로 **필드 이름을 바꾸지 않고** 새 표에서 같은 모양으로 채운다. web 은 public 후보 경로와 `ContextCandidateChanged` 를 한 곳도 쓰지 않는다(`grep -r heymoa-web/src` 0건). ai 는 1.1 세션이 새 이름을 받았다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 거절 사유 61 → 26 은 `ContextApplyRejectReason` 을 세었고, 컬럼 129 → 42 는 V31·V37·V38·V39 정의를 세었다. 읽는 곳 0 인 표(`revision_links`·`run_drops`)와 컬럼(`terminal_*`·`candidate_ids_json` 등)은 `contextclassification/` 의 SELECT 전부를 뽑아 대조했다. 확정 세그먼트 본문 불변은 `TranscriptSegment.text` 가 `val` 이고 UPDATE 경로가 없는 것으로 확인 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 패키지 밖 호출자 넷 — `analysis/`(`GetOrCaptureAnalysisCandidateLedgerHandler` 가 `AnalysisCandidateLedgerQueryDao` 로 현재 판을 읽음), `agentcontext/`(`GetInternalNoteContextService` 같은 DAO), `note/presentation/ws`(`NoteTopicEventListener`·`NoteTopicMessage`), `common/…/GlobalExceptionHandler`(컨텍스트 예외 매핑). 마이그레이션은 origin/dev 최댓값 V42 → **V43**. 테스트 19 파일이 `renderedLineMap`·`RenderedContextLine`·`ContextLineSource` 를 만든다. 테스트 더블은 없다(전부 IT·DocsTest) |
| 되돌리기 | 복구 비용은 얼마인가 | 코드는 revert 로 돌아온다. V43 의 컬럼·테이블 삭제는 안 돌아온다 — 지운 값은 읽는 소비자가 없어 버린다(spec 실패와 되돌리기). rename 과 FK 재지정은 되돌릴 수 있다. 되돌리기가 온전한 시점은 V43 이 프로덕션에 적용되기 전까지 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 없다. `proposal_relations` 는 사용자 결정으로 범위 밖(별도 이슈)으로 옮겨 닫았다(spec `c3cd74a`) |

spec 을 코드와 대조해 어긋난 것은 없다. 한 가지 spec 에 없던 사실을 여기 적는다 — `analysis` 와 `agentcontext` 가 후보 원장을 읽는다는 것. 둘 다 `AnalysisCandidateLedgerQueryDao` 하나를 거치므로 그 DAO 를 새 표에 맞추면 끝이고, 내보내는 DTO 모양은 그대로다.

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V43__proposal_ledger.sql` | (신규) | 옛 `context_candidates` 삭제 → `context_candidate_revisions`→`proposals`, `context_operation_events`→`proposal_changes`, `context_candidate_evidence`→`proposal_citations`, `context_classification_runs`→`transcript_analysis_runs` rename → `proposal_changes.id` 를 `feed_seq` 로 (PK), `source_proposal_id`·`source_revision` 채움(revision 행의 candidate_id·revision_no−1, REAFFIRM 은 evidence 의 revision), `proposals.origin_change_id`·`proposal_citations.origin_change_id` 를 `(run_id, output_ordinal)` 로 채움 → 컬럼 rename(`candidate_id`→`proposal_id`, `revision_no`→`revision`, `created_sequence`→`origin_sequence`, `segment_id`→`transcript_segment_id`, `evidence_role`→`role`, runs `id`←`run_key`, `from/to_sequence`→`start/end_sequence`) → `metadata JSONB NOT NULL DEFAULT '{}'` 셋 → `drop_reasons TEXT[]` (run_drops 에서 채움) → 컬럼 삭제 → `context_candidate_anchors`·`context_operation_revision_links`·`context_run_drops`·`context_resolutions`·`context_resolution_results` 삭제 → outbox 두 표의 FK 를 `run_id`·`change_id` 로. 되돌릴 수 없는 삭제마다 SQL 주석 |
| `domain/ContextClassificationRun.kt` | JPA @Entity, 20 컬럼 | 삭제. run 은 JDBC 로 간다(유일한 @Entity 였음). `AuditableEntity` 의존이 사라짐 |
| `domain/ContextCandidateTypes.kt` | kind·status·closeReason·role·operation enum | 그대로. 값은 안 바뀐다 |
| `domain/ContextCandidateSemanticKey.kt` | RESOLVE 결과 의미 키 | 그대로 |
| `application/dto/ApplyContextClassificationCommand.kt` | 20 최상위 + RenderedContextLine·ContextLineSource·ContextShortlistChannel | 최상위 넷. delta 안 evidence 는 `segmentId`·`role`·`metadata`, ordinal 없음, `proposalMetadata`·`metadata`. 세 타입 삭제 |
| `presentation/api/dto/ApplyRunRequest.kt` | 필드 집합 exact 검사와 파싱 | 새 모양. exact 검사 유지 |
| `presentation/api/dto/ApplyRunPayloadCodec.kt` | JCS 정규화·해시 | 삭제 |
| `application/ContextApplyValidator.kt` | 61 사유, 줄 맵·shortlist·파생·해시 검증 | 세그먼트 조회(note 범위, sequence) + 배치 범위 + head CAS + role 규칙 + 상한. 26 사유 |
| `application/ContextApplyRejectReason.kt` | 61 값 | 26 값. 줄·순서·해시·offset·파생·shortlist·버전·시각·anchor·낡음 삭제, `EVIDENCE_LINE_UNKNOWN`→`CITATION_SEGMENT_UNKNOWN`, `EVIDENCE_SOURCE_MISMATCH`→`CITATION_SEQUENCE_OUT_OF_BATCH` |
| `application/ContextSnapshotKeyCalculator.kt` · `ContextSnapshotRangeValidator.kt` | 키 재계산·창 범위 검증 | 삭제 (범위 검증은 스냅샷 GET 쪽 것만 `GetContextClassificationSnapshotService` 안에 남김) |
| `application/ContextCandidateContentValidator.kt` | 코드포인트 + jtokkit 토큰 | 코드포인트만 + metadata 크기 상한 상수 |
| `application/ApplyContextClassificationRunHandler.kt` · `StartContextClassificationRunHandler.kt` · `RejectContextClassificationRunHandler.kt` · `ApplyContextClassificationRunService.kt` | 2단계 run, 해시 비교, 파생값 저장, 스냅샷 재조회 | run 행 insert(id=runKey, start/end, drop_reasons) → head·세그먼트 조회 → 검증 → 변경·판·인용 insert → completed_at. 해시·STALE·terminal 캐시 없음 |
| `application/ContextClassificationStore.kt` · `infra/persistence/JdbcContextClassificationStore.kt` | candidates UPDATE, revisions·evidence·anchors·links·resolutions·drops insert, outbox payload 조립 | proposals·proposal_citations INSERT 만(`ON CONFLICT DO NOTHING`), proposal_changes insert 가 먼저. outbox 는 `change_id` FK 와 줄어든 payload. 이름은 `JdbcProposalLedgerStore` |
| `application/ContextClassificationRunRepository.kt` · `infra/persistence/ContextClassificationRunRepositoryImpl.kt` · `ContextClassificationRunJpaRepository.kt` | JPA + native insert | JDBC 하나로. `ON CONFLICT (id) DO NOTHING`. status·포화·집계 CASE 를 갖는 조회 하나(`TranscriptAnalysisRunQueryDao`) |
| `application/ContextClassificationRunResult.kt` · `GetContextClassificationRunService.kt` | terminal 캐시로 replay | run 행 + 변경·판 조회로 조립. `payloadHash`·`conflictingPayloadHash` 없음 |
| `application/ContextClassificationQueryDao.kt` · `infra/persistence/ContextClassificationQueryDaoImpl.kt` · `GetContextClassificationSnapshotService.kt` · `dto/ContextClassificationSnapshot.kt` | 창·배치·head(ordinal 포함) | 창·배치·head(ordinal 없음, `DISTINCT ON`). `snapshotKey` 없음 |
| `application/ContextOperationFeedQueryDao.kt` · `infra/persistence/ContextOperationFeedQueryDaoImpl.kt` · `dto/ContextCandidateOperationFeed.kt` · `GetContextCandidateOperationsService.kt` | events·resolutions JOIN | proposal_changes·proposals·proposal_citations. `resolvesProposalId` 는 RESOLVE 변경의 `source_proposal_id`. `metadata` 실음 |
| `application/ContextCandidateViewerQueryDao.kt` · `infra/persistence/ContextCandidateViewerQueryDaoImpl.kt` · `dto/ContextCandidateViewerProjection.kt` · `GetContextCandidatesService.kt` · `GetContextCandidateRevisionsService.kt` | candidates·revisions·resolutions JOIN, runs 집계 컬럼 | proposals head, run 요약 CASE. 응답 필드 이름만 바뀜(`proposalId`·`citations`·`resolvesProposalId`·`runs`) |
| `application/AnalysisCandidateLedgerQueryDao.kt` · `infra/persistence/AnalysisCandidateLedgerQueryDaoImpl.kt` · `dto/AnalysisCandidateLedger.kt` | candidates+revisions+evidence 현재 판 | proposals head + citations. **DTO 모양 유지** (ai 계약) |
| `application/ContextOperationSnapshotValidator.kt` · `ContextOperationOutboxDecoder.kt` · `ContextOutboxMessageCodec.kt` · `StrictOutboxJsonReader.kt` · `ContextOperationOutboxModels.kt` · `dto/ContextOutboxDelivery.kt` · `RelayContextOutboxService.kt` | payload 재검증·격리 | 모양 디코드만. 모르는 필드 무시. `OutboxProjectionException` 삭제. 옛 필드 집합(줄·source·anchor·origin·actor·scope)도 통과 |
| `presentation/api/InternalContextClassificationController.kt` · `InternalContextCandidateOperationController.kt` · `ContextCandidateController.kt` | 옛 경로 | `/internal/v1/notes/{noteId}/transcript-analysis-snapshot`, `…/transcript-analysis-runs/{runId}` (PUT·GET), `…/proposal-changes`, `/v1/notes/{noteId}/proposals`, `…/proposals/{proposalId}/revisions`. 옛 경로 없음 |
| `presentation/api/dto/ContextClassificationResponses.kt` · `ContextCandidateOperationResponses.kt` · `ContextCandidateResponses.kt` | 옛 필드 이름 | `proposalId`·`targetProposalId`·`citations`·`resolvesProposalId`·`runId`·`runs`·`proposals` |
| `note/presentation/ws/dto/NoteTopicMessage.kt` · `NoteTopicEventListener.kt` · 루트 `asyncapi.yml` | `ContextCandidateChanged`·`ContextClassificationBatchApplied` | `ProposalChanged`·`TranscriptAnalysisRunApplied`, 필드 `proposalId`·`citations`·`resolvesProposalId` |
| `common/presentation/api/GlobalExceptionHandler.kt` · `application/ContextRunKeyExceptions.kt` | PayloadHash·SnapshotStale·RunKeyPayloadMismatch·TerminalReplay·SnapshotRangeInvalid 매핑 | 남는 것만 — RunNotFound·ApplyInvalid·RunKeyNoteMismatch. `AppErrorType` 의 안 쓰는 값 정리 |
| `application/ContextClassificationMetrics.kt` | legacy 창 지표 등 | `legacyContextRangeOmitted` 삭제 |
| `build.gradle.kts` | erdtman JCS · jtokkit | 둘 삭제 |
| `src/test/…/support/docs/ExposedEnumContractTest.kt` | `ContextLineSource`·`ContextShortlistChannel` 항목 | 삭제. `ContextApplyRejectReason` 26 값 |
| `src/test/…/contextclassification/**` 27 파일 | `renderedLineMap`·해시·shortlist fixture | 새 요청 모양. `ApplyRunPayloadCodecTest`·`AiPayloadHashFixtureContractTest`·`ContextClassificationSnapshotTest`(키) 삭제, 나머지는 fixture 교체 |
| `docs/superpowers/…` · `harness/` | | 손대지 않는다 |

배치 결정 둘. run 조회의 status·포화·집계 CASE 는 **`TranscriptAnalysisRunQueryDao` 한 곳**에 두고 뷰어·run 응답·배치 outbox 가 그것을 부른다. Kotlin 클래스 이름은 표 이름을 따른다(`Proposal*`·`ProposalChange*`·`ProposalCitation*`·`TranscriptAnalysisRun*`) — 패키지는 `contextclassification` 그대로 둔다(패키지 rename 은 diff 를 두 배로 만들고 얻는 것이 없다).

## 순서

### 1. 릴레이 재검증과 외부 의존성 제거

- 바꾸는 것: `ContextOperationSnapshotValidator` 의 전이·개수·의미 중복 검사와 `OutboxProjectionException` 삭제, `StrictOutboxJsonReader` 의 `exact` 를 "아는 필드만 읽기"로, `ContextCandidateContentValidator` 의 토큰 검사 삭제, `ApplyRunPayloadCodec` 은 아직 둠(3 에서). `build.gradle.kts` 에서 jtokkit 삭제. 관련 테스트 정리
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.application.RelayContextOutbox*' --tests 'com.heymoa.contextclassification.application.ContextCandidateContentValidatorTest' --tests 'com.heymoa.contextclassification.application.ContextOutboxMessageCodecTest'`
- 되돌리기: 이 커밋만 revert 하면 된다. 스키마 무관

### 2. V43 마이그레이션과 저장소 재작성 — 계약은 그대로

- 바꾸는 것: V43 (위 표). `JdbcContextClassificationStore` → `JdbcProposalLedgerStore`, run JPA 엔티티·리포지토리 → JDBC, `TranscriptAnalysisRunQueryDao`(CASE 한 곳), 스냅샷·피드·뷰어·분석 DAO 를 새 표로. **요청·응답 계약과 경로는 이 단계에서 안 바뀐다** — 옛 필드는 받아서 버리고(`renderedLineMap` 은 세그먼트 매핑에만 쓰고 저장 안 함), 응답 필드는 계산해서 낸다. 파생 컬럼이 사라져 replay·뷰어 값이 CASE 로 나오는 것을 IT 로 고정
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.*IT'`
- 되돌리기: 코드는 revert. V43 은 프로덕션 적용 전까지만 온전히 되돌아간다. 이 단계가 되돌릴 수 없는 지점이다

### 3. apply 요청 계약 축소

- 바꾸는 것: `ApplyRunRequest`·`ApplyContextClassificationCommand`·`ContextApplyValidator`·`ContextApplyRejectReason` 새 모양(최상위 넷, evidence 는 segmentId·role, ordinal 없음, metadata 셋). `ApplyRunPayloadCodec`·`ContextSnapshotKeyCalculator`·`ContextSnapshotRangeValidator`(apply 쪽) 삭제, erdtman JCS 삭제, `ApplyContextClassificationRunService` 의 해시 비교·STALE 삭제, `GlobalExceptionHandler`·`ContextRunKeyExceptions` 정리. `InternalContextClassificationControllerDocsTest` 와 apply IT 들의 fixture 교체
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.*' --tests 'com.heymoa.support.docs.ExposedEnumContractTest'`
- 되돌리기: 이 커밋 revert. 2 는 그대로 서 있다

### 4. 응답·경로·메시지 이름

- 바꾸는 것: 세 컨트롤러 경로, 응답 DTO 필드(`proposalId`·`citations`·`resolvesProposalId`·`runId`·`runs`·`proposals`), 스냅샷의 `snapshotKey`·`ordinal` 제거, run 응답의 해시 둘 제거, `NoteTopicMessage`·`NoteTopicEventListener`·`asyncapi.yml`. DocsTest 셋과 `docs/asyncapi` 지원 테스트 갱신. `AnalysisCandidateLedger` 는 **안 바꾼다**
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.presentation.*' --tests 'com.heymoa.note.*' --tests 'com.heymoa.support.docs.*'` 와 `npx --yes @asyncapi/cli validate asyncapi.yml`
- 되돌리기: 이 커밋 revert

### 5. metadata 가 요청에서 피드까지 흐르는지

- 바꾸는 것: 요청 `metadata`·`proposalMetadata`·`citations[].metadata` → 세 표 → 피드 응답. 크기 상한 상수와 거절 사유 하나(`METADATA_TOO_LARGE`). 서버 코드 어디에도 metadata 안의 키를 읽는 곳이 없음을 IT 하나로 고정(임의 키를 넣고 그대로 돌아오는지)
- 검증: `./gradlew test --tests 'com.heymoa.contextclassification.application.ApplyContextClassification*IT' --tests 'com.heymoa.contextclassification.application.GetContextCandidateOperationsServiceIT'`
- 되돌리기: 이 커밋 revert. 컬럼은 2 에서 이미 있다

### 6. 계약 미러

- 바꾸는 것: `./gradlew clean openapi3` 로 `build/api-spec/openapi3.yml` 생성 → docs 레포 `contracts/specs/openapi3-server.yml` 미러, `asyncapi.yml` → `contracts/specs/asyncapi-web-server.yml` 의 노트 토픽 구간(합본이라 그 구간만), `contracts/README.md` 의 경로·operation 수. 절차는 skill `pr-flow`. 미러 PR 이 구현 PR 보다 먼저
- 검증: 미러 diff 에 apply·run·스냅샷·피드·public 후보 경로와 노트 토픽 메시지만 있고 다른 경로 diff 가 0 인지 눈으로 확인
- 되돌리기: docs 미러 revert

## 실제로 간 길 (2026-09-02)

순서 2·3·5 는 한 커밋(`727f20d6`)으로 함께 갔다. 옛 요청 모양을 새 표 위에 잠시 얹는 일이 버릴 코드라 나누지 않았다.
사용자와 조각 단위로 뜯어보며 정한 것이 spec 과 다른 자리는 ③ 댓글과 같다.

- 저장은 JdbcTemplate 이 아니라 JPA 엔티티 + Querydsl 이다. `proposals`·`proposal_citations` 는 다른 표처럼 TSID `id` PK 를 두고 자연키는 UNIQUE, `updated_at` 을 둔다(`AuditableEntity`)
- 연산은 `domain/operation/` 에 규칙과 효과를 가진 모듈 하나씩(`ProposalOperations` 등록부). 핸들러에 연산 `when` 이 없다
- metadata 는 경계에서 JSON 객체인지만 보고 문자열로 흐른다(`@JdbcTypeCode(SqlTypes.JSON)` + `String`). jsonb 가 공백을 정규화하므로 되읽은 값을 문자열로 비교하면 안 된다
- outbox 는 payload 를 버리고 `change_id` 만 남긴다. 릴레이가 원장에서 투영하고 batch outbox 표는 V43 에서 합쳤다. APP-546 에 남는 것은 커밋 직후 발행과 표 제거뿐이다
- 거절 사유는 23개. 상한값 둘(metadata 크기·스냅샷 창)과 릴레이 배치 크기는 설정으로 뺐다
- `context_outbox_events.change_id` 는 NOT NULL 이 아니다(run 행이 NULL)

## 마지막 관문

6 뒤에 `./gradlew spotlessCheck build` 를 통째로 한 번. CI 가 멈춰 있어(2026-08-01 부터) **이것이 유일한 자동 관문**이다 — PR 에 빨간불조차 안 뜬다. 그 다음 `./gradlew clean openapi3` 를 다시 돌려 6 의 미러와 같은지 대조하고, `npx --yes @asyncapi/cli validate asyncapi.yml`.

배포 뒤 볼 것(spec 실패와 되돌리기): 새 거절 사유가 정상 흐름에서 나오는지, ai 배포 전까지의 거절이 ai 배포 뒤 멈추는지, 옛 모양 outbox 행이 격리되지 않고 소비되는지.

## 안 하는 것

- outbox 테이블 제거와 커밋 직후 발행 — [APP-546](https://linear.app/minswon/issue/APP-546)
- operation 별 role 규칙 검증의 AI 이관 — [APP-547](https://linear.app/minswon/issue/APP-547)
- AMEND 근거 이월 — [APP-542](https://linear.app/minswon/issue/APP-542). 이 이슈의 새 표 위에서
- `proposal_relations` 표 — 별도 이슈(미발행). 마감 안에 543 을 더 키우지 않기로
- `contextclassification` 패키지 이름과 `AnalysisCandidateLedger`(ai 계약) 필드 이름
- ai 쪽 전후 처리·번호 공간·세그먼트 본문 기록 — 1.1 세션의 미발행 후속(APP-538 에 예약)
