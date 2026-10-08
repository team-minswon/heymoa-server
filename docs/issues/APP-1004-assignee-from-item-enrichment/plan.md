# APP-1004 회의 뒤 분석의 담당·기한이 검토 항목과 할 일에 붙지 않습니다

spec 없이 이슈 본문을 입력으로 갑니다. 독립 버그 수정이고 PRO-57과 무관합니다. 단일 모듈 구조(`origin/dev` c0c98a8a) 기준입니다.

## 원인

담당·기한은 요청 B 의 `ITEM_ENRICHMENT` 에서 나오는데, 서버는 RELATIONS 의 `assignments` 로만 검토 항목의 `assignee` 를 채웠습니다
(`ReceiveMeetingAnalysisCallbackService` 의 `reviews.ensure(noteId, relations?.assignments)`). 새 ai 는 RELATIONS 에 담당을 싣지 않아 그 목록은
늘 비었고, `ITEM_ENRICHMENT` 결과는 검토 응답의 `suggestedAssignment` 로만 나갔습니다. 확정(`ApproveMeetingReviewHandler`)은 `item.assignee`·`item.due` 만 씁니다.

## 변경 목록

| 파일 | 변경 |
|---|---|
| `analysis/application/ApplyItemEnrichmentToReviewHandler.kt` (신규) | `ITEM_ENRICHMENT` 결과를 `edited=false` 인 검토 항목의 담당·기한에 반영합니다. 검토본을 **잠금 조회로 먼저** 읽습니다. 확정된 검토본은 건너뜁니다. 결과에 값이 없는 필드는 지금 값을 유지합니다. 바뀐 항목마다 `MeetingReview.replace`(기존 revision 규칙)를 부르므로 항목·검토본 revision 이 오릅니다. `edited` 는 올리지 않습니다 |
| `analysis/application/ReceiveMeetingAnalysisCallbackService.kt` | 결과에 `ITEM_ENRICHMENT` 가 있으면 `ensure` 대신 위 핸들러를 부릅니다(없으면 만들고 반영). 기존 `latest` 조건 안이라 재요청 뒤 늦게 온 옛 요청은 반영하지 않습니다 |
| `analysis/domain/MeetingAnalysisStage.kt` | `LEGACY` 단계가 `ITEM_ENRICHMENT` 도 요청합니다(아래 3번) |
| `analysis/application/CaptureMeetingAnalysisRequestHandler.kt` | `enrichmentRetryable` 에 「판 2 요청 A 일 때만」 조건 한 줄. 옛 요청은 담당 영역을 안에 함께 받으므로 요청 B 를 따로 보내지 않습니다 |
| `analysis/infra/MeetingReviewLifecycleLog.kt` | `회의 검토본 담당·기한 반영 완료`(커밋 뒤, `itemCount`·`revision`)와 `… 건너뜀`(`reason=CONFIRMED`) |
| 시험 | 아래 |

`MeetingAnalysisChanged` 는 새로 발행하지 않습니다. 콜백 서비스가 저장 트랜잭션 안에서 이미 `changed(noteId)` 를 부르고 노트 토픽 리스너가 커밋 뒤에 보내므로,
반영을 그 호출보다 앞에 두는 것으로 「반영 → revision 상승 → 커밋 뒤 이벤트」가 됩니다. 롤백되면 반영과 이벤트가 같이 사라집니다.

### 락 순서

콜백은 요청 행을 잠근 뒤 검토본을 잠급니다(요청 → 검토본). 사용자 편집은 노트 → 검토본, 확정은 검토본만 잠급니다. 검토본을 잡고 요청 행을 기다리는 경로가 없어 새 교착 경로는 없습니다.
검토본을 비잠금으로 먼저 읽으면 그 사이 커밋된 사람의 편집이 영속성 컨텍스트에 낡게 남아 `edited` 판정이 틀리므로, 핸들러는 첫 조회를 잠금 조회로 합니다.
확정은 잠그기 전에 검토본 스냅샷을 읽는데(기존 구조), 그 사이 반영이 커밋되면 RR 직렬화 실패로 기존 재시도(`ApproveMeetingReviewService`)가 새 스냅샷으로 다시 읽습니다.

## 3번 판단: two-phase 꺼진 경로

- 운영 값: `application.yml` 기본 `analysis.two-phase: false`, 그러나 `deploy/ecs/taskdef.json` 이 `ANALYSIS_TWO_PHASE=true`(APP-921 #356)로 켭니다. **운영은 켜져 있어** 이번 수정의 핵심 경로는 켜진 쪽(요청 B)입니다. 꺼진 쪽은 기본 프로필(테스트)과 랩 한 환경입니다
- 새 heymoa-ai 는 옛 모양(`schemaVersion` 없음) 요청에도 판 2 로 답하고(`MeetingAnalysisSourceMatchHandler` 주석), 요청의 `requestedRegions` 를 자유롭게 받습니다(`CreateMeetingAnalysisRequest`). 따라서 옛 요청에 `ITEM_ENRICHMENT` 를 더해 요청하면 ai 가 같은 응답 안에서 담당을 냅니다
- 선택: **legacy 단계 영역에 `ITEM_ENRICHMENT` 추가**. 꺼진 경로를 없애는 쪽은 플래그를 가정한 시험·분기가 넓게 걸려 크고 위험합니다. 추가 쪽은 한 줄이고 켜진 환경을 안 바꿉니다
  - 기존 상수 `MeetingAnalysisSchema.LEGACY_REGIONS` 는 그대로 둡니다. DB 마이그레이션 기본값·`MeetingAnalysisRequest.create` 기본 인자·이미 보관된 옛 요청이 이 셋을 가정합니다. 새로 만드는 옛 요청만 넷을 요청합니다
  - 옛 요청 판별은 `EVALUATION ∈ requestedRegions` 라 영향이 없고, 흐름 영역 목록은 요청 영역에서 읽으므로 옛 요청의 흐름에 `ITEM_ENRICHMENT` 가 자연히 나타납니다
  - 이미 보관된 3영역 옛 요청의 콜백은 그대로 받습니다(`regionsMatch` 는 요청 때 보관한 영역과 대조)
- 영향 범위: 꺼진 환경에서만 새 옛 요청이 4영역을 요청합니다. 운영(켜짐)의 요청 A·B 본문은 그대로입니다

## 시험

- 통합 `MeetingAnalysisAcceptanceTest` (two-phase 켠 공유 컨텍스트)
  - (a) 기존 흐름 시험을 확장: 요청 B 종결 뒤 검토 항목의 `assignee`·`due` 가 채워지고, 확정한 할 일(`ProjectTask`)에 그대로 실립니다
  - (b) 신규: 사람이 담당·기한을 고친 항목은 요청 B 결과가 늦게 와도 바뀌지 않습니다(`suggestedAssignment` 는 그대로 나갑니다)
- 통합 `ReceiveMeetingAnalysisCallbackServiceIT`: 옛 요청이 `ITEM_ENRICHMENT` 를 요청하고 결과가 검토본에 반영되며 revision 이 오르고 변경 이벤트가 한 번 나감, 이미 사람이 고친 항목은 덮지 않음
- Kotest `ApplyItemEnrichmentToReviewHandlerTest`: 채움·판 상승, 사람이 고친 항목, 기한만 있는 결과(담당 유지), 결과에 없는 항목·값이 같은 결과(판 유지), 확정된 검토본, 담당을 받지 않는 종류
- 영역 목록을 직접 단언하던 기존 둘(`MeetingAnalysisPayloadFactoryTest` 옛 요청, `MeetingAnalysisRequestIT` 요청 본문)의 기대값만 넷으로 고쳤습니다. 이름은 안 바꿨습니다

## 증거

- 변경 전 이 워크트리에서 `spotlessCheck build` 통과, 테스트 2923건 실패 0 (`test-results.sh gen` 으로 기준 목록)
- 변경 후 `spotlessCheck build` 통과, 2932건 실패 0. 기준 대비 감소·개명 0, 늘어난 것은 9건(Kotest 6, IT 2, 인수 1)이며 모두 이번 시험입니다
- `clean openapi3` 뒤 `openapi3.yml`·`asyncapi.yml` 해시가 `origin/dev` c0c98a8a 기준과 같습니다(`contract.sh compare`: 차이 없음). REST 모양·마이그레이션·새 의존성 없음

## 랩에서 볼 것

- 로그(Loki): `회의 검토본 담당·기한 반영 완료: noteId=…, reviewId=…, itemCount=N, revision=R` — 요청 B 종결 직후 한 줄. 확정 뒤 늦게 오면 `… 건너뜀: …, reason=CONFIRMED`
- DB: `meeting_review_items` 의 해당 노트 항목 `assignee_*`·`due`·`revision`(요청 전보다 +1)·`edited=false`, `meeting_reviews.revision` 상승. 확정 뒤 `project_tasks.assignee_*`·`due`
- 켜진 환경: 요청 B 콜백 전 항목 담당 없음 → 후 채워짐. 꺼진 환경: 단일 요청 `requested_regions` 에 `ITEM_ENRICHMENT` 가 들어 있고 같은 콜백에서 채워짐(랩 F2.6)

## 남은 위험

- 꺼진 환경의 새 옛 요청이 ITEM_ENRICHMENT 를 같은 응답에서 내는 것은 ai 입력 스키마와 서버 코드로만 확인했고 실제 ai 와는 랩에서 처음 맞춥니다. 안 나오면 그 영역 실패로 흐름만 비고 담당은 비어 있습니다(이전과 같음)
- 비사람 편집(`edited=false`)이지만 RELATIONS 에서 이미 담당이 들어간 옛 응답 항목은, 결과에 값이 있으면 ITEM_ENRICHMENT 값으로 바뀝니다(같은 생산자의 더 나중 판정)
- 반영된 담당이 화면에는 안 보이고(APP-607) 확정 때 그대로 할 일에 실립니다. 이미 담당 없이 확정된 운영 할 일은 소급하지 않습니다

## 랩 시험 기록 (2026-10-08)

env-001 하나에 같은 ai(`9559bdfe`)·web(`9eece1c5`)을 두고 server만 바꿔 `smoke`를 돌렸다. 시험 뒤 env·박스 임시 사본·S3 번들은 모두 지웠다.

| 실행 ID | server | two-phase | F2.6 참여자 이름 담당 | 비고 |
|---|---|---|---|---|
| `20261008T020807Z` | 운영과 같은 `c0c98a8a` | 꺼짐 | **실패** — 담당 없는 할 일 5/5 | 수정 전 증상 재현. 같은 실행에 F2.9도 실패(4항목) |
| `20261008T024200Z` | 수정 `cd40170f` (`local:960c4c1154fe`) | 꺼짐 | **통과** | 할 일 5/5 담당 라벨(A·B·C), 기한 2건. 서버 로그 `회의 검토본 담당·기한 반영 완료: itemCount=5, revision=6` |
| `20261008T025611Z` | 수정 `cd40170f` | 켜짐 (`ANALYSIS_TWO_PHASE=true`, 운영과 같은 모양) | **통과** | 할 일 3/3 담당 라벨, 기한 2건. 로그 `itemCount=3` |

- 남은 실패는 이번 수정과 무관한 LLM 품질이다. F2.9 「[업체] 검토본」(`이슈·질문 없음`)은 수정 전 기준선(`20261007T120103Z`)부터 같은 모양으로 실패했고, 수정 전 4항목에서 1항목으로 줄었다. F5.1 개념 요약 `UNAVAILABLE`은 ai가 빈 답을 돌려준 것(`first_answer_ms=없음`)이고 이력이 `✗✓✓✗`로 오락가락한다.
- 첫 수정 server 빌드는 박스의 Docker 빌드에서 `compileKotlin` OOM으로 죽었다(`origin/dev`의 Dockerfile이 `gradle.properties`를 복사하지 않는 기존 결함, PRO-57의 `COPY . .`가 해결). 박스의 임시 사본에서만 복사 한 줄을 더해 빌드했고 저장소는 건드리지 않았다.
- 박스 qa 키트(`qa/tests/flow.spec.ts`)에서 F2.6을 `expect.soft`에서 `expect`(hard)로 되돌려 커밋했다(박스 lab 저장소 `aff51f3`, 원격 없음).
- 못 한 것: 사람이 고친 항목이 요청 B 결과로 덮이지 않는 순서는 랩에서 만들지 않았다(통합 시험이 고정함). 운영 배포 뒤 새로 확정된 회의의 할 일에 담당이 붙는지는 읽기 전용 조회로 확인해야 한다(이슈 완료 기준 4번).
