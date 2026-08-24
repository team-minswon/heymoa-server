# APP-459 후보 revision 조회와 Note 실시간 전달 구현 순서

- 이슈: [APP-459](https://linear.app/minswon/issue/APP-459)
- spec: docs `docs/app-459/candidate-revision-delivery:projects/PRO-33-회의-중-맥락-연결/spec/APP-459/spec.md` · spec PR 미머지 · base `f0c6925` · local content SHA-256 `7775ac2db740f21eee68a0b380ae41b6da08818d12aa1a9396da1c7d7bafd9fa`
- 프로젝트 브랜치: `project/pro-33-realtime-meeting-context` ← `dev`
- APP 브랜치: `feature/app-459/candidate-revision-delivery` ← APP-453 `7c556e3` + APP-458 `1338ba5`
- 병합: APP-453 → 프로젝트 브랜치 squash 뒤 APP-459를 최신 프로젝트 브랜치로 rebase하고 squash, 프로젝트 브랜치 → `dev` rebase
- 검증: `./gradlew spotlessCheck build`

spec은 사용자 요청에 따라 로컬 docs worktree에서 읽었다. docs commit·push·PR을 하지 않았으므로 commit
SHA 대신 branch/base와 파일 content SHA-256을 함께 기록한다. spec을 커밋하면 이 머리말을 commit SHA로
교체하고 content hash가 같은지 확인해야 한다.

검토용 계약은 docs spec 폴더의 `docs/openapi.yaml`과 `docs/asyncapi.yaml`이다. 구현 중 새 field나 상태를
추가하지 않고, 실제 생성 OpenAPI와 server 루트 AsyncAPI를 두 제안에 맞춘다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | APP-452의 `CandidateRevisionSnapshot`, operation당 outbox 한 건, RESOLVE result lineage를 원문과 대조했다. 결과 revision의 public operation은 `RESOLVE`이고 status/count는 저장 snapshot을 읽는다. docs OpenAPI와 AsyncAPI 제안은 각각 Redocly와 AsyncAPI CLI가 구조를 검증했다. |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 현재 relay query에 `ORDER BY occurred_at, id`, broker에 `setPreservePublishOrder(true)`, scheduler batch 100과 기본 `PT5S`가 실제 코드에 있다. targeted contextclassification test와 `OpenApi3NormalizerTest`는 현재 branch에서 통과했지만 512-token, immutable outbox, RESOLVE projection 결함을 검출하지 못했다. |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `contextclassification` 저장·조회·relay, public controller/DTO, `NoteTopicEvent`·mapper·message, REST Docs normalizer, root AsyncAPI와 message coverage test가 영향을 받는다. 외부 소비자는 heymoa-web APP-454이고 heymoa-ai는 APP-452 payload를 바꾸지 않는다. |
| 되돌리기 | 복구 비용은 얼마인가 | V31은 delivery 상태 컬럼과 index만 추가한다. relay scheduler를 끄면 REST 정본은 남고 event만 멈춘다. public endpoint/message 제거는 원장 데이터를 바꾸지 않는다. APP-453 V30이 배포된 뒤 snapshot schema를 되돌리는 것은 데이터 변환이 필요하므로 APP-459 전에 선행 수정한다. |
| 사람에게 물은 것 | spec의 열린 질문에 답이 났나 | answer-from-server 추가 답변 3~6과 web·AI 교차 리뷰에서 status, content, coverage, delivery, live/postprocess 자리, 전체 목록 count, RESOLVE 의미를 확정했다. spec 열린 질문은 없다. |

## 시작 조건

APP-459 구현 commit을 만들기 전에 `feature/app-453/candidate-store-publish`가 다음 조건을 만족해야 한다.

- V30 revision row가 APP-452 `CandidateRevisionSnapshot` required 값을 불변 보존한다
- status 행렬과 NFC·500 code points·`o200k_base` 512-token write invariant를 강제한다
- AI/server 511/512/513-token golden parity가 통과한다
- operation event와 revision snapshot을 분리하고 self-contained immutable outbox를 operation당 하나 저장한다
- RESOLVE 하나가 Question FROM/TO, `RESOLUTION_RESULT` 1~3건, outbox 한 건만 만든다
- successful run이 from/to sequence와 두 saturation flag를 저장한다
- APP-453 관련 전체 테스트와 `./gradlew spotlessCheck build`가 통과한다

이 조건이 충족되지 않으면 APP-459 branch에서 우회 보정하지 않는다. APP-453 branch를 먼저 고치고 그
commit을 base로 다시 받는다.

## 무엇을 건드리나

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V32__context_candidate_delivery.sql` | 신규 | operation outbox에 `failed_at`·safe failure code를 추가하고 successful run용 batch delivery outbox·pending index를 생성 |
| `contextclassification/application/dto/ContextCandidateViewerProjection.kt` | 신규 | REST와 topic mapper가 공유할 candidate/evidence/applied range projection |
| `contextclassification/application/ContextCandidateViewerQueryDao.kt` | 신규 | head·history·range·transcript 표시 metadata 조회 port |
| `contextclassification/infra/persistence/ContextCandidateViewerQueryDaoImpl.kt` | 신규 | ledger와 transcript를 정해진 정렬로 읽는 JDBC projection |
| `contextclassification/application/GetContextCandidatesService.kt` | 신규 | Note membership 뒤 snapshot 조회 |
| `contextclassification/application/GetContextCandidateRevisionsService.kt` | 신규 | candidate가 같은 note인지 감춘 채 history 조회 |
| `contextclassification/presentation/api/ContextCandidateController.kt` | 신규 | public GET endpoint 둘 |
| `contextclassification/presentation/api/dto/ContextCandidateResponses.kt` | 신규 | REST와 Note topic이 재사용할 closed response DTO |
| `contextclassification/application/ContextOutboxDeliveryRepository.kt` | 신규 | pending row 조회, published/failed 격리 port |
| `contextclassification/infra/persistence/ContextOutboxDeliveryRepositoryImpl.kt` | 신규 | `(occurred_at,id)` 잠금 조회와 row별 상태 변경 |
| `contextclassification/application/ContextOutboxMessageCodec.kt` | 신규 | APP-452 candidate operation과 APP-459 batch payload strict decode |
| `contextclassification/application/RelayContextOutboxService.kt` | locator relay | immutable payload 변환, RESOLVE fan-out, poison row 격리 |
| `contextclassification/infra/ContextOutboxRelayScheduler.kt` | candidate locator relay 호출 | 두 outbox의 pending head를 합치는 delivery relay 호출과 기존 PT5S/batch 100 유지 |
| `contextclassification/application/ApplyContextClassificationRunHandler.kt` | candidate operation outbox만 저장 | successful terminal마다 self-contained batch applied outbox 한 건 추가 |
| `note/application/event/NoteTopicEvent.kt` | 전사·회의·채팅 event | candidate changed와 batch applied event 추가 |
| `note/presentation/ws/dto/NoteTopicMessage.kt` | 기존 Note topic message | 두 context message와 shared response DTO 추가 |
| `note/presentation/ws/NoteTopicEventListener.kt` | 기존 event mapper | context event를 기존 destination으로 변환 |
| `asyncapi.yml` | context message 없음 | AsyncAPI 제안의 message 둘과 best-effort recovery 설명 |
| `src/test/resources/openapi/context-classification-schemas.yml` | internal APP-453 schema fixture | public candidate/range 상태 행렬 exact schema 추가 |
| `src/test/kotlin/com/heymoa/support/docs/OpenApi3Normalizer.kt` | APP-453 schema 정규화 | public schema `oneOf`과 shared required field 정규화 |
| `src/test/kotlin/com/heymoa/support/docs/OpenApi3NormalizerTest.kt` | 기존 fixture 검증 | public status matrix와 DTO exact 검증 |
| `src/test/kotlin/com/heymoa/contextclassification/**` | APP-453 test만 있음 | query, relay, RESOLVE, security, recovery IT 추가 |
| `src/test/kotlin/com/heymoa/note/presentation/ws/**` | 기존 message test | 실제 직렬화·순서·send 실패 격리 검증 |
| `src/test/kotlin/com/heymoa/support/docs/asyncapi/**` | 기존 message coverage | 새 message type과 schema coverage 추가 |

## 순서

### 1. public candidate 조회 projection

- 바꾸는 것:
  - `ContextCandidateViewerQueryDao`와 JDBC 구현을 추가한다.
  - head는 `(created_sequence, candidate_id)`, history는 `revision`, evidence는
    `(sequence, segment_id, role)`, ranges는 `(from_sequence, to_sequence, run_key)` 오름차순으로 읽는다.
  - operation은 operation event와 `RESOLUTION_RESULT` lineage에서 읽고 status·closeReason·count는 revision
    snapshot에서 읽는다. operation→status와 `revision - 1` 계산은 만들지 않는다.
  - range boundary segment를 join해 `fromStartedAtMs`와 `toEndedAtMs`를 회의 축 값으로 반환한다.
  - `GetContextCandidatesService`, `GetContextCandidateRevisionsService`가 먼저
    `NoteAccessHandler.requireNoteMember`를 실행한다. candidate가 다른 note거나 없으면 같은 404로 처리한다.
  - normal empty, partial, rejected run fixture를 만들어 `APPLIED | PARTIAL_RECORDED`만 `appliedRanges`에
    포함되는지 확인한다.
- 검증:
  - `./gradlew test --tests '*GetContextCandidatesServiceIT' --tests '*GetContextCandidateRevisionsServiceIT'`
- 되돌리기: 신규 read projection과 service만 제거하면 원장과 기존 internal API는 그대로다.

### 2. public REST와 OpenAPI 상태 행렬

- 바꾸는 것:
  - `ContextCandidateController`와 `ContextCandidateResponses`를 추가한다.
  - list response는 `candidates`, `appliedRanges`; history는 `candidateId`, `revisions`를 반환한다.
  - nullable field를 생략하지 않는다. REST와 Note topic mapper가 같은
    `ContextCandidateRevisionResponse`, `ContextClassificationAppliedRangeResponse`를 사용한다.
  - `ContextCandidateControllerDocsTest`에서 성공, 인증 없음 401, 노트·candidate 접근 불가 404를 문서화한다.
  - REST Docs descriptor에 TSID/runKey pattern, enum, min/max, date-time, nullable을 기록한다.
  - 일반 descriptor가 표현하지 못하는 status matrix는 `context-classification-schemas.yml`과
    `OpenApi3Normalizer`에서 세 `oneOf` branch로 고정한다.
  - `ExposedEnumContractTest`가 kind, operation, revisionSource, status, closeReason, evidence role,
    applyStatus 값을 exact 비교한다.
- 검증:
  - `./gradlew test --tests '*ContextCandidateControllerDocsTest' --tests '*OpenApi3NormalizerTest' --tests '*ExposedEnumContractTest'`
  - `./gradlew clean openapi3`
  - 생성물에서 endpoint 둘, shared candidate required field, status `oneOf`, 401/404를 직접 확인한다.
- 되돌리기: controller와 presentation DTO를 제거하면 된다. read projection은 내부 검증에 남겨도 데이터에 영향이 없다.

### 3. batch outbox와 delivery 실패 격리

- 바꾸는 것:
  - V32는 이미 `published_at`이 있는 APP-452 operation outbox에 `failed_at`, `failure_code`와
    `published_at IS NULL AND failed_at IS NULL` pending partial index를 추가한다. 오류 원문과 payload를 별도 오류
    컬럼에 복제하지 않는다.
  - operation event FK와 1:1인 APP-452 outbox에 batch pseudo operation을 넣지 않는다. V32는
    `context_classification_batch_outbox_events`를 따로 만들고 `run_id` unique, note/run FK, immutable range payload,
    `occurred_at`, `published_at`, `failed_at`, `failure_code`와 pending partial index를 둔다.
  - apply transaction은 `APPLIED | PARTIAL_RECORDED` terminal마다 모든 candidate operation outbox를 쓴 뒤
    range를 담은 batch outbox를 한 건 저장한다.
    `REJECTED_OUTPUT`과 reject handler는 저장하지 않는다.
  - codec은 APP-452 candidate operation v2와 batch applied v1을 strict decode한다.
  - relay는 operation·batch outbox의 pending head를 각각 잠그고 합친 결과를 `(occurred_at,id)`로
    정렬한다. 한 row의 decode/projection 실패를 해당 table의 safe failure code로 격리한 뒤 다음 row를
    계속 처리한다.
  - candidate operation은 immutable snapshot을 사용한다. transcript text와 ms 좌표만 transcript projection에서
    보강하고, ledger candidate/revision/evidence를 다시 hydrate하지 않는다.
  - RESOLVE outbox 한 건은 Question `changeOrdinal=0`, result `resultOrdinal+1` 순으로 application event를 만든다.
    모든 message가 outbox TSID eventId를 공유한다.
- 검증:
  - `./gradlew test --tests '*ContextClassificationAtomicityIT' --tests '*RelayContextOutboxServiceIT' --tests '*ContextOutboxMessageCodecTest'`
  - 테스트는 operation/outbox count, normal empty batch, rejected 제외, poison row 뒤 정상 row 처리, malformed
    payload 비노출, RESOLVE 순서와 rollback을 단언한다.
- 되돌리기: scheduler를 끄면 delivery가 멈추고 REST는 유지된다. V31 컬럼 drop은 가능하지만 이미 기록된
  published/failed 상태는 잃으므로 배포 뒤에는 migration을 되돌리지 않고 reader를 끄는 쪽을 택한다.

### 4. Note topic message와 AsyncAPI

- 바꾸는 것:
  - `NoteContextCandidateChangedEvent`, `NoteContextClassificationBatchAppliedEvent`를 Note application event에 추가한다.
  - `NoteTopicMessage`에 `context.candidate.changed`, `context.classification.batch.applied`를 추가하고 shared REST
    response DTO를 중첩한다.
  - candidate message required는 `type,eventId,changeOrdinal,occurredAt,candidate`, batch는
    `type,eventId,occurredAt,range`다.
  - `NoteTopicMessageMapper`가 event의 저장 시각을 그대로 직렬화한다. relay 현재 시각을 만들지 않는다.
  - root `asyncapi.yml`에 새 message와 REST recovery, dedup key, best-effort guarantee를 기록한다.
  - `NoteTopicWebSocketDocsTest`는 실제 Kotlin DTO JSON을 schema에 대조하고
    `AsyncApiMessageCoverageTest`가 두 type을 요구하게 한다.
  - contract test에 candidate state key `(candidateId, revision)`, public message key
    `(eventId, changeOrdinal)`, batch key `eventId`를 exact 단언한다.
  - 기존 `setPreservePublishOrder(true)`와 relay `ORDER BY`를 회귀 테스트로 고정한다.
- 검증:
  - `./gradlew test --tests '*NoteTopicWebSocketDocsTest' --tests '*NoteTopicEventListenerTest' --tests '*AsyncApiMessageCoverageTest'`
  - `npx --yes @asyncapi/cli validate asyncapi.yml`
- 되돌리기: 새 message mapper와 AsyncAPI 선언을 제거한다. 기존 Note topic message와 destination은 바뀌지 않는다.

### 5. REST recovery와 전체 흐름 인수 검증

- 바꾸는 것:
  - `ContextCandidateDeliveryAcceptanceTest`를 추가해 apply → REST → relay → Note topic 흐름을 검증한다.
  - 같은 `(candidateId,revision)` event 중복과 역순 뒤 REST head가 최신인지 확인한다.
  - REAFFIRM은 candidate event를 만들지 않지만 successful batch event 뒤 REST evidence가 늘어나는지 확인한다.
  - AFTER_COMMIT STOMP send 실패가 apply transaction, 전사 final event, 회의 종료를 rollback하지 않는지 확인한다.
  - membership 상실 뒤 REST는 404, topic revalidation은 구독 해제이며 candidate/evidence count를 노출하지 않는지 확인한다.
  - v1 producer와 public schema 모두 `revisionSource=LIVE`만 허용하는지 contract test에서 고정한다.
    `POSTPROCESS`는 실제 producer 이슈와 web parser 선행 수용이 준비된 뒤 additive change로 추가한다.
- 검증:
  - `./gradlew test --tests '*ContextCandidateDeliveryAcceptanceTest' --tests '*NoteTopicSubscriptionInterceptorTest'`
- 되돌리기: 테스트 단계라 runtime 변경이 없다. 실패하면 앞 단계 중 원인이 있는 commit으로 돌아가 고친다.

### 6. 생성 계약과 cross-repo handoff

- 바꾸는 것:
  - `./gradlew clean openapi3` 생성물을 docs `contracts/specs/openapi3-server.yml`에 미러할 준비를 한다.
  - server root `asyncapi.yml`의 Note topic 구간만 docs `contracts/specs/asyncapi-web-server.yml`에 옮긴다.
  - web은 internal OpenAPI path를 제외한 mirror를 `openapi3.yml`에 반영하고 `pnpm orval`을 실행한다.
    생성된 `ContextCandidateRevision`이 `closeReason: RETRACTED | RESOLVED | null`과 세 상태 branch를
    유지하는지 산출물을 직접 확인한다.
  - web Zod/MSW draft가 `changeOrdinal`, `revisionSource`, `appliedRanges`, RESOLVE result operation을 exact하게
    받는지 담당자에게 handoff한다.
  - 로컬-only 작업에서는 SHA를 꾸미지 않는다. 실제 mirror commit이 생긴 뒤 PR Impact에 docs/web SHA를 기록한다.
- 검증:
  - server OpenAPI endpoint path 수와 `/internal/**` path 수를 각각 기록한다.
  - docs OpenAPI·AsyncAPI validator와 web `pnpm orval`, typecheck, 관련 Zod test를 각 repo에서 실행한다.
- 되돌리기: 계약 mirror는 server 구현과 함께 움직여야 한다. server를 되돌리면 docs와 web mirror도 같은 순서로 되돌린다.

## 마지막 관문

APP-459 branch를 APP-458 `1338ba5` base로 rebase한 뒤 다음을 실행한다.

```bash
./gradlew clean openapi3
npx --yes @asyncapi/cli validate asyncapi.yml
./gradlew spotlessCheck build
codex exec review --base 1338ba5
```

CI가 잠정 중단돼 있어 `./gradlew spotlessCheck build`가 유일한 server gate다. review의 P1·P2를 모두
처리하고 같은 명령을 다시 통과한 뒤 원격 브랜치까지만 동기화한다. 사용자 지시에 따라 PR과 merge는
금지한다.

## 안 하는 것

- APP-452 classifier 판단과 APP-466 watermark·retry·ABANDONED 정책
- APP-458 `ADDED | MODIFIED | UNCHANGED` diff DTO와 POSTPROCESS 생산 구현
- 사람 숨기기·편집·고정·수정 제안과 PRO-34 검토 UI
- WebSocket replay cursor, durable broker, transport-level at-least-once
- pagination과 `totalCount`; 현재 count는 `candidates.length`다
- applied range로 semantic recall을 추정하는 UI

---

<!--
규약
- 이 plan은 docs worktree의 APP-459 spec content SHA-256과 함께 검토한다.
- spec이 commit되면 머리의 ref·SHA를 commit 기준으로 교체한다.
- 구현 코드를 이 문서 작성 단계에서 수정하지 않는다.
-->
