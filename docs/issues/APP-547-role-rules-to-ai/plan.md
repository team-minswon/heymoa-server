# 연산별 근거 role 규칙 검증의 AI 이관 — 구현 순서

- 이슈: [APP-547](https://linear.app/minswon/issue/APP-547)
- spec: docs `docs/app-547/role-rules-to-ai:projects/PRO-45-실시간-맥락-역할-경계-정리/spec/APP-547/spec.md` @ `57f342f`
- 프로젝트 브랜치: `pro-45/실시간-맥락-역할-경계-정리` ← `dev`
- APP 브랜치: `feat/app-547/role-rules-to-ai` ← `pro-45/실시간-맥락-역할-경계-정리` (fb79c192, APP-549 병합 후)
- 병합: APP → PRO 는 squash (`[APP-547] …` 커밋 하나). PRO → `dev` 는 프로젝트 끝에 rebase. 계약 미러가 구현보다 먼저 docs main 에 들어간 뒤 병합한다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 바뀌는 계약은 `TranscriptAnalysisRunResponse.rejectionReason` 의 enum 값 집합 하나다. `InternalTranscriptAnalysisControllerDocsTest` 와 `OpenApi3Normalizer` 둘 다 `ContextApplyRejectReason.entries` 에서 값 목록을 만들므로 enum 에서 값을 지우면 생성물이 따라온다. `ExposedEnumContractTest` 는 값 목록을 리터럴로 못박고 있어 같이 고친다(그것이 이 테스트의 역할이다). 경로·필드·`AppErrorType.CONTEXT_APPLY_INVALID`·asyncapi 는 손대지 않는다. docs 미러 `contracts/specs/openapi3-server.yml` 은 dc161ee 가 pro-44+pro-45 합집합이므로 이번에도 `origin/pro-44` 를 합친 임시 트리에서 `clean test --tests '*DocsTest' openapi3` 로 생성한다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 이 댄 숫자는 둘이다. "role 거절을 단언하는 서버 테스트 0건" — `origin/pro-45 @ fb79c192` 에서 `CITATION_ROLE_NOT_ALLOWED\|CITATION_ROLE_MISSING\|TARGET_NOT_QUESTION\|RESULT_KIND_QUESTION\|CONTENT_UNCHANGED\|RESULT_SEMANTIC_DUPLICATE` 를 `src/test` 에서 찾아 확인했다(`ExposedEnumContractTest` 의 값 목록만 걸린다). "AI 가 명제 467 중 17 을 잃었다" 는 heymoa-ai `contract/wire.py` 주석의 AI 쪽 기록이고 spec 도 그렇게 적었다. 서버 plan 이 기대는 값은 아니다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `CitationRule`·`CitationRuleViolation`·`contentMustChange` 를 읽는 곳은 `ApplyTranscriptAnalysisRunHandler` 하나다(연산 모듈 밖 검색). `LedgerPlanContext.newProposal` 을 부르는 곳은 `CreateOperation`·`ResolveOperation` 둘이고 컨텍스트를 만드는 곳은 핸들러 하나다. 설정 접두어 `context-classification.*` 는 `application.yml`·`application-test.yml`·Properties 셋·`TranscriptAnalysisPublishScheduler` 의 `@ConditionalOnProperty`/`@Scheduled(fixedDelayString)` 에 있고 `application-prod.yml`·`deploy/` 에는 없다. `application.yml` 의 `enabled` 가 env `CONTEXT_OUTBOX_RELAY_ENABLED` 를 읽는데 deploy 에 그 변수가 없으므로 이름을 같이 바꾼다. 옛 어휘 타입을 쓰는 곳은 `contextclassification` 밖에서 `agentcontext`(`InternalNoteContextResponse`)·`analysis`(`AnalysisCandidate*` 는 이름 그대로 두고 import 만)·`note/presentation/ws`·`common/presentation/api/GlobalExceptionHandler`·`support/docs`·`support/acceptance`·`acceptance` 다. 마이그레이션은 파일 이름 둘만 바뀐다 |
| 되돌리기 | 복구 비용은 얼마인가 | 셋 다 코드 revert 로 끝난다. 규칙 삭제 뒤 저장된 "표에 어긋난" 행은 남지만 되돌린 서버도 기존 행을 거절하지 않는다. 마이그레이션 이름 변경은 pro-45 가 dev 밖이라 적용된 DB 가 테스트 컨테이너뿐이다. 되돌릴 수 없는 방향은 반대다 — pro-44 의 `V43` 이 이미 `origin/dev` 에 있어 pro-45 가 번호를 안 밀면 dev 에 합칠 수 없다. 설정 접두어는 옛 키가 남은 환경이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 둘 다 AI 쪽 몫이다(ai 이슈 번호, AI 가 표를 풀지). 서버 구현은 그 답에 걸리지 않는다. ai 이슈가 나오면 Linear 관계만 잇는다 |

spec 과 코드가 어긋난 곳은 없다. spec 이 plan 에 맡긴 결정 하나 — `CitationRuleViolation` 이 COUNT 하나만 남을 때 `CitationRule` 을 어떻게 둘지 — 는 아래 "건드리는 것" 에서 정한다: `CitationRule` 과 `CitationRuleViolation` 을 지우고 `ProposalOperation.citations` 를 `IntRange` 로 바꾼다. 핸들러가 `!in` 한 줄로 검사하고, `ApplyLimits` 가 상한 상수를 가진다.

## 건드리는 것

경로는 이름 정리 **전** 이름이다. 3단계가 전부 옮긴다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V43__proposal_ledger.sql` · `V44__publish_from_ledger.sql` | pro-45 의 마이그레이션 둘. pro-44 의 `V43` 과 번호가 겹친다 | `V44__proposal_ledger.sql` · `V45__publish_from_ledger.sql`. 내용은 그대로 |
| `domain/operation/ApplyLimits.kt` | `MAX_DELTAS`·`MAX_SEMANTIC_UNITS` | `MAX_CITATIONS`(지금 연산마다 리터럴인 상한 3)와 `MAX_RESULTS`(RESOLVE 결과 상한 3)를 더한다 |
| `domain/operation/ProposalOperation.kt` | `citations: CitationRule`·`contentMustChange: Boolean` | `citations: IntRange`. `contentMustChange` 삭제 |
| `domain/operation/CitationRule.kt` · `CitationRuleViolation.kt` | role 집합과 개수 구간, 위반 종류 셋 | 삭제 |
| `domain/operation/{Create,Amend,Correct,Retract,Resolve,Reaffirm}Operation.kt` | role 집합을 선언한다 | `citations = 0..ApplyLimits.MAX_CITATIONS`(RESOLVE 는 `0..0`, `results = 1..ApplyLimits.MAX_RESULTS`). `contentMustChange` 줄 삭제 |
| `domain/operation/LedgerPlanContext.kt` | `newProposal` 이 SUPPORTS 인용의 `minOf` | `fromSequence` 를 받아 배치 안 인용(`sequence >= fromSequence`)의 `minOrNull() ?: fromSequence` |
| `application/ApplyTranscriptAnalysisRunHandler.kt` | `contentMustChange` 검사, `citations()` 가 `CitationRule.check` 분기, `result()` 가 `RESULT_KIND_QUESTION`, 컨텍스트 생성 | content 불변 검사 삭제, 인용 개수 `!in` 한 줄, 결과 kind 검사 삭제, 컨텍스트에 `command.fromSequence` 전달. `TARGET_NOT_QUESTION`·`RESULT_SEMANTIC_DUPLICATE` 는 그대로 |
| `application/ContextApplyRejectReason.kt` | 거절 사유 23개 | `CITATION_ROLE_NOT_ALLOWED`·`CITATION_ROLE_MISSING`·`RESULT_KIND_QUESTION`·`CONTENT_UNCHANGED` 삭제 |
| `src/test/kotlin/com/heymoa/support/docs/ExposedEnumContractTest.kt` | 거절 사유 값 목록 리터럴 | 넷을 뺀 목록 |
| `src/test/kotlin/com/heymoa/contextclassification/application/ApplyTranscriptAnalysisRunServiceIT.kt` | 여섯 연산·거절·배치 밖 인용 검사 | "표와 어긋난 role 조합·인용 0건·QUESTION 결과·같은 content 가 저장되어 피드로 돌아온다" 와 "`createdSequence` 계산 기준" 검사를 더한다 |
| `src/main/resources/application.yml` · `src/test/resources/application-test.yml` | `context-classification.{apply,snapshot,outbox-relay}` | `transcript-analysis.{apply,snapshot,publish}`. env `CONTEXT_OUTBOX_RELAY_ENABLED` → `TRANSCRIPT_ANALYSIS_PUBLISH_ENABLED` |
| `infra/TranscriptAnalysis{Apply,Snapshot,Publish}Properties.kt` · `infra/TranscriptAnalysisPublishScheduler.kt` | 옛 접두어를 리터럴로 든다 | 새 접두어 |
| 패키지 `com.heymoa.contextclassification` 전체 (main 130 · test 8) | | `com.heymoa.proposal`. IDE 이동 뒤 `AbstractIntegrationTest` 등 다른 패키지의 import 가 따라오는지 본다 |
| `domain/ContextCandidateKind.kt` · `ContextCandidateStatus.kt` · `ContextCandidateCloseReason.kt` · `ContextCandidateRevisionSource.kt` · `ContextCandidateOperation.kt` · `ContextEvidenceRole.kt` · `ContextCandidateSemanticKey.kt` | 옛 어휘 enum·값 객체 | `ProposalKind` · `ProposalStatus` · `ProposalCloseReason` · `ProposalRevisionSource` · `ProposalOperationKind` · `CitationRole` · `ProposalSemanticKey` |
| `application/ContextApplyRejectReason.kt` · `application/exception/ContextApplyInvalidException.kt` | | `TranscriptAnalysisRejectReason` · `TranscriptAnalysisApplyInvalidException`. `GlobalExceptionHandler` 의 `when` 분기 이름도 |
| `src/test/kotlin/com/heymoa/support/acceptance/ContextCandidateSteps.kt` · `acceptance/ContextCandidate{Delivery,Recovery}AcceptanceTest.kt` | | `ProposalSteps` · `Proposal{Delivery,Recovery}AcceptanceTest`. 한글 메서드명은 그대로 |
| `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt` | `normalizeContextClassificationSchemas` | `normalizeProposalSchemas` |
| `docs/issues/APP-547-role-rules-to-ai/plan.md` | (신규) | 이 문서 |

**바꾸지 않는 것.** `analysis` 의 `MeetingItemEvidence`·`SourceCandidate`, `AnalysisCandidateLedger*`·`AnalysisCandidateEvidenceLink`(agentcontext 계약 필드 `candidateLedger` 의 DTO), `V37__context_candidate_delivery.sql` 주석, `AppErrorType.CONTEXT_APPLY_INVALID`, asyncapi.

## 순서

### 1. 마이그레이션 번호 이동

- 바꾸는 것: `git mv` 로 `V43__proposal_ledger.sql` → `V44__proposal_ledger.sql`, `V44__publish_from_ledger.sql` → `V45__publish_from_ledger.sql`. 내용은 손대지 않는다. `origin/dev` 최댓값은 pro-44 에서 들어온 `V43__drop_agent_chat_seq.sql` 이다(plan 작성 시점 확인). 브랜치를 팔 때 `git ls-tree -r origin/dev --name-only -- src/main/resources/db/migration | sort -V | tail -1` 로 다시 본다 — 그 사이 dev 에 `V44` 가 들어왔으면 `V45`·`V46` 으로 민다
- 검증: `./gradlew test --tests '*ApplyTranscriptAnalysisRunServiceIT'` — Flyway 가 새 번호로 빈 스키마에 V1~V45 를 적용하고 컨텍스트가 뜨면 된다
- 되돌리기: 이 커밋만 revert 하면 원상복구된다. 적용된 DB 는 테스트 컨테이너뿐이다

### 2. 규칙 삭제 · `originSequence` · 거절 사유 · 계약 미러

- 바꾸는 것: 위 표의 `ApplyLimits`·`ProposalOperation`·연산 모듈 여섯·`CitationRule`·`CitationRuleViolation`·`LedgerPlanContext`·`ApplyTranscriptAnalysisRunHandler`·`ContextApplyRejectReason`·`ExposedEnumContractTest`. `ApplyTranscriptAnalysisRunServiceIT` 에 검사 둘을 더한다 — (a) CONDITIONS 만 단 CREATE, REFUTES 만 단 CORRECT, 인용 없는 CREATE, kind 가 QUESTION 인 RESOLVE 결과, 대상과 같은 content 의 AMEND 가 한 run 에서 적용되고 `proposal-changes` 피드에 그대로 돌아온다. (b) 인용 없는 CREATE 의 `createdSequence` 가 `fromSequence` 이고, 배치 앞 REFERENCES 와 배치 안 인용을 함께 단 CREATE 의 `createdSequence` 가 배치 안 인용의 최소다. 기존 "RESOLVE 대상이 QUESTION 이 아니면 `TARGET_NOT_QUESTION`" 은 지금 검사가 없으므로 (a) 옆에 한 줄 더한다
- 검증: `./gradlew test --tests '*ApplyTranscriptAnalysisRunServiceIT' --tests '*ExposedEnumContractTest' --tests '*InternalTranscriptAnalysisControllerDocsTest'` 통과. 그다음 `./gradlew clean openapi3` 로 `build/api-spec/openapi3.yml` 의 `TranscriptAnalysisRunResponse.rejectionReason` enum 에 지운 넷이 없음을 확인
- 계약 미러: `origin/pro-44` 를 합친 임시 워크트리에서 `./gradlew clean test --tests '*DocsTest' openapi3` 로 생성해 docs `contracts/specs/openapi3-server.yml` 에 복사하고 `contracts/README.md` 상태 칸의 두 SHA 를 갱신한다. 별도 docs 브랜치 `docs/app-547/openapi-mirror`, PR 은 마감(`/moa:finalize`)에서 연다. 합친 트리는 1단계 뒤라 V43 충돌이 없어 전체 테스트도 뜬다
- 되돌리기: 이 커밋만 revert 하면 원상복구된다. 그 사이 저장된 "표에 어긋난" 행은 남는다(spec "실패와 되돌리기")

### 3. 이름 정리

- 바꾸는 것: 위 표의 패키지·타입·설정 접두어·env 변수·테스트 클래스·normalizer 메서드. IDE 의 rename/move 를 쓰고 손으로 문자열 치환하지 않는다. `application.yml` 주석의 옛 표 이름(`outbox`)도 같이 고친다. 커밋 하나에 전부 넣는다 — 나누면 중간 커밋이 컴파일되지 않는다
- 검증: `git grep -n -E "ContextCandidate|ContextEvidence|ContextApply|contextclassification|context-classification|CONTEXT_OUTBOX" -- src` 가 `V37__context_candidate_delivery.sql` 한 줄만 남기는지 본다. `./gradlew spotlessCheck build` 는 마지막 관문에서 돈다 — 이 단계는 이름만 바뀌므로 컴파일과 위 검색이 검증이다
- 되돌리기: 이 커밋만 revert 하면 원상복구된다. 설정 키가 바뀌므로 revert 뒤에도 옛 키가 남은 환경은 없어야 한다(지금 없다)

## 마지막 관문

3단계 뒤 `./gradlew spotlessCheck build` 를 통째로 한 번, 이어서 `./gradlew clean openapi3` 를 한 번 돌린다. 계약 미러의 생성은 2단계에서 했지만 3단계의 이름 정리가 생성물에 영향을 주지 않는지(경로·스키마 수·enum 값이 같은지) 마지막에 다시 대조한다 — 타입 이름은 계약에 안 나가므로 같아야 한다.

CI 는 PR 에서 `spotlessCheck build` 를 돌지만(APP-532) 그물이지 게이트가 아니다 — **로컬에서 먼저 통과시킨다.** asyncapi 는 안 건드리므로 검증하지 않는다. `codex exec review --base pro-45/실시간-맥락-역할-경계-정리` 를 돌리고 P1·P2 를 처리한 뒤 PR 을 연다. PR 본문의 영향 절에 미러 SHA 와 생성 출처 두 SHA 를 적는다.

## 안 하는 것

- AMEND 이월 — [APP-542](https://linear.app/minswon/issue/APP-542). 이 브랜치가 pro-45 에 합쳐진 뒤 새 어휘 위에서 시작한다
- heymoa-ai 의 표 변경과 CORRECT SUPPORTS 파생 제거 — ai 이슈(미발행)
- `AnalysisCandidate*` 이름과 agentcontext 응답의 `candidateLedger` — 분석 lane 계약. 필요하면 별도 이슈
- pro-44 와 pro-45 가 같은 미러 파일을 덮는 문제의 정책. 이번은 549 와 같은 합집합 생성으로 넘긴다
- 옛 거절 행의 `rejection_reason` 백필

---

<!--
규약
- 날짜를 쓰지 않는다. 순서는 이슈 번호가, 시점은 git 과 Linear 가 안다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-nnn-<slug>/plan.md 에 저장한다.
- 보조 문서는 같은 이슈 폴더의 docs/ 아래에만 저장한다.
-->
