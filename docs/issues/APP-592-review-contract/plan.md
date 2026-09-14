# 검토 화면 서버 계약 보강 — 구현 순서

- 이슈: [APP-592](https://linear.app/minswon/issue/APP-592)
- spec: docs `origin/docs/app-592/review-contract:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-592/spec.md` @ `ce36060`
- 프로젝트 브랜치: `pro-34/회의-결과-확정과-프로젝트-연결` ← `dev`
- APP 브랜치: `feat/app-592/review-contract` ← `pro-34/회의-결과-확정과-프로젝트-연결` (@ `079e8a82`)
- 병합: APP → PRO 는 `merge-worktree.sh` squash, PRO → `dev` 는 rebase (프로젝트 마감 때 PR 하나)
- 검증: `./gradlew spotlessCheck build`

web 검토 화면이 공개 계약만으로 요약·그래프를 그리고, 대체·할 일 변경 제안의 선택을 저장하고, 이슈·질문에
담당·기한을 정하게 한다. 끝나면 확정은 본문의 노드 목록 대신 저장된 `END` 로 옛 노드를 끝낸다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나는 것은 spec 이 정한 하나뿐이다. docs `contracts/specs/openapi3-server.yml` @ `6e7e7ff` 에 `/v1/notes/{noteId}/meeting-review`·`/items`·`/items/{itemId}`·`/approval` 이 있고 `/summary` 는 없다. `MeetingApprovalRequest` 는 `endNodeIds` 를 필수 배열로 갖고, `replacements[].target` 은 `itemId`·`revision` 뿐이다. 새 경로는 기존과 겹치지 않고, 응답 확장은 필드 추가다. 깨지는 것은 확정 본문의 `endNodeIds` 제거이고, 소비자 web(APP-464)은 착수 전이다. `openapi3-ai.yml` 의 SUMMARY 스키마는 heymoa-ai 원본이라 이 레포는 읽기만 한다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 에 수치 근거가 없다. 설계가 기대는 코드 사실은 열어서 확인했다. 재요청 허용 상태 `RequestMeetingAnalysisService.RETRYABLE`, 기존 검토본을 되돌려주는 `CreateMeetingReviewHandler.ensure`, SUMMARY 를 걸러 내는 `MeetingAnalysisCallbackReader.read`, 노드 담당·기한을 null 로 내는 `ProjectKnowledgeQueryDaoImpl.nodes`, heymoa-ai `ApprovedItem.__post_init__` 의 담당 검사, 모르는 필드 거절이 AI 응답 읽기(`MeetingAnalysisJson`)에만 있다는 것, `Note.projectId` 가 `val` 인 것 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `endNodeIds` 는 main 셋(`MeetingApprovalRequest`·`ApproveMeetingReviewCommand`·`ApproveMeetingReviewHandler`)과 test 넷(`ApproveMeetingReviewServiceIT`·`ApproveMeetingReviewControllerApiTest`·`ApproveMeetingReviewControllerDocsTest`·`MeetingReviewDocumentation`). `ASSIGNEE_ON_NON_TASK` 는 main 셋·test 없음. `NODE_NOT_CURRENT` 는 main 둘·test 없음. `MeetingReviewItem(` 생성은 main 둘·test 여덟이고 새 필드에 기본값을 두면 그대로 컴파일된다. `MeetingSummaryReader.overview` 소비자는 `GetInternalNoteContextService` 하나. SUMMARY 콜백을 만드는 테스트 경로는 `Fixtures.meetingAnalysis` 인데 수신 검증을 거치지 않고 요청 행에 바로 저장한다. 그 fixture 문자열 `GetInternalNoteContextServiceIT.SUMMARY` 는 클러스터 없이 `headline.clusters:[1]` 이라 spec 의 짝 규칙을 어긴다. 마이그레이션은 V46 하나이고 `origin/dev` 최댓값은 V45 다. 새 서비스는 `MeetingReviewControllerDocsTest`(WebMvcTest)에 `@MockkBean` 하나를 더할 뿐 `@SpringBootTest` 컨텍스트를 가르지 않는다 |
| 되돌리기 | 복구 비용은 얼마인가 | 4단계만 스키마를 바꾼다. V46 제자리 수정이라 revert 하면 로컬·개발 DB 는 Flyway 체크섬이 달라져 비우고 다시 띄워야 한다. 테스트는 매번 빈 DB 라 영향이 없고 운영에는 pro-34 가 나간 적이 없다. 나머지 단계는 커밋 revert 로 끝난다. 되돌릴 수 없는 것은 확정이 쓴 `ended_at` 이고 지금 `endNodeIds` 와 같은 성질이다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | spec 열린 질문은 없다. plan 을 쓰다 찾은 수신 검증 빈칸 둘(RELATIONS 없는 SUMMARY 성공, 클러스터·문단 `ordinal` 짝)은 사용자가 spec 에 넣기로 정했고 `ce36060` 과 Linear ③ 댓글에 있다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/MeetingSummaryResultRequest.kt` | (신규) | SUMMARY 결과 DTO. 모양·짝 규칙은 `@AssertTrue` 메서드, 메시지가 거절 사유 |
| `src/main/kotlin/com/heymoa/analysis/application/dto/MeetingSummaryResult.kt` | (신규) | `MeetingAnalysisResult` 구현. `references` 에 명제 참조 전부, `citations` 는 빈 집합 |
| `src/main/kotlin/com/heymoa/analysis/application/dto/MeetingSummaryRegion.kt` | (신규) | 보관 원문의 SUMMARY 영역 상태·결과 판·결과 |
| `src/main/kotlin/com/heymoa/analysis/presentation/api/MeetingAnalysisCallbackReader.kt` | SUMMARY 를 걸러 내고 `overview` 는 JSON 트리에서 글만 꺼낸다 | SUMMARY 도 결과 DTO 로 읽고, RELATIONS 없는 SUMMARY 성공·RELATIONS 에 없는 관계 키를 거절한다. `summary(callbackBody)` 를 열고 `overview` 가 그것을 쓴다 |
| `src/main/kotlin/com/heymoa/analysis/application/MeetingSummaryReader.kt` | `overview` 하나 | `summary` 를 더한다 |
| `src/main/kotlin/com/heymoa/common/domain/AiResultInvalidException.kt` | (신규) | AI 결과 거절 공통 예외. 분석 요청 ID·깨진 불변식·깨진 필드 경로가 메시지 |
| `src/main/kotlin/com/heymoa/analysis/infra/ai/AiResultReading.kt` | (신규) | 받은 결과 읽기(검사·400)와 저장본 읽기(불변식 위반·500), 필드 경로 뽑기 |
| `src/main/kotlin/com/heymoa/common/presentation/api/validation/Validation.kt` | 위반 메시지(사유 코드)를 넘기는 `check` | 위반한 속성 경로를 돌려주는 함수 |
| `src/main/kotlin/com/heymoa/analysis/domain/MeetingAnalysisRejectReason.kt` | 필드마다 붙은 수신 거절 사유 | 서버가 기대는 불변식만 |
| `src/main/kotlin/com/heymoa/project/domain/ProjectAnalysisRejectReason.kt` | 같음 | 같음 |
| `src/main/kotlin/com/heymoa/analysis/application/exception/MeetingAnalysisResultInvalidException.kt`·`MeetingAnalysisRejectReasons.kt`, `project/application/exception/ProjectAnalysisResultInvalidException.kt`·`ProjectAnalysisRejectReasons.kt` | 도메인별 예외와 코드 변환 | 삭제 |
| AI 결과 DTO 9개(`*ResultRequest`·`*ReceiptPayload`·참조 요청) | `message = "CODE"` | 코드 없이 규칙만 |
| `MeetingAnalysisResponseReader`·`MeetingAnalysisRequestReader`·`ProjectAnalysisResponseReader`·`ProjectAnalysisCallbackReader`·`ProjectSummaryRequestReader` | 형식 오류를 도메인별 예외로 | 받은 것은 공통 예외, 저장본은 불변식 위반 |
| `MeetingAnalysisCallbackController`·`ProjectAnalysisCallbackController`·`DispatchMeetingAnalysisRequestHandler`·`DispatchProjectAnalysisRequestHandler`·`RequestMeetingAnalysisHandler`·`ReadMeetingAnalysisFlowHandler`·`ReceiveProjectSummaryCallbackService`·`GlobalExceptionHandler` | 요청 ID 없이 읽음, 도메인별 예외 | 요청 ID 를 넘기고 공통 예외로 |
| `src/main/kotlin/com/heymoa/analysis/application/ReceiveMeetingAnalysisCallbackService.kt` | `targetsInProject` 가 도착이 노드나 할 일인지만 본다 | `endsTarget` 이면 노드만 받는다 |
| `src/main/kotlin/com/heymoa/analysis/domain/MeetingReviewSummaryStatus.kt` | (신규) | `SUCCEEDED`·`FAILED`·`NOT_AVAILABLE` |
| `src/main/kotlin/com/heymoa/analysis/application/dto/MeetingReviewSummary.kt` | (신규) | 화면 어휘로 조립한 요약 값 |
| `src/main/kotlin/com/heymoa/analysis/application/MeetingReviewSummaryFactory.kt` | (신규) | 영역·RELATIONS 결과·검토본으로 요약 값을 만든다. 순수 계산이고 불변식 위반만 `check` |
| `src/main/kotlin/com/heymoa/analysis/application/GetMeetingReviewSummaryService.kt` | (신규) | 노트 멤버 확인 → 최신 요청 → 검토본 → Factory |
| `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/MeetingReviewSummaryResponse.kt` | (신규) | 요약 응답 DTO |
| `src/main/kotlin/com/heymoa/analysis/presentation/api/MeetingReviewController.kt` | GET 하나·POST·PATCH | `GET /summary` 를 더하고, 응답 조립에 대체 대상 내용을 넘긴다 |
| `src/main/kotlin/com/heymoa/analysis/domain/MeetingReviewItem.kt` | 담당은 할 일만 가진다는 주석, 인용·원본 참조 embeddable | 담당을 받는 kind 규칙 하나, `decisions` 필드와 `ReviewDecision` embeddable |
| `src/main/kotlin/com/heymoa/analysis/application/AddMeetingReviewItemService.kt` | `kind != ACTION_ITEM` 이면 담당·기한 거절 | 도메인 규칙을 부른다 |
| `src/main/kotlin/com/heymoa/analysis/application/UpdateMeetingReviewItemService.kt` | 같은 거절, `item == changed` 로 `edited` 판정 | 도메인 규칙을 부르고, 선택을 검증·저장하며, `edited` 는 선택을 뺀 값으로 판정한다 |
| `src/main/kotlin/com/heymoa/analysis/domain/MeetingReviewRejectReason.kt` | `ASSIGNEE_ON_NON_TASK` 포함 셋 | 이름을 뜻에 맞게 바꾸고 선택 사유 둘을 더한다 |
| `src/main/kotlin/com/heymoa/analysis/domain/MeetingSuggestionDecision.kt` | (신규) | `END`·`KEEP`·`APPLIED` |
| `src/main/kotlin/com/heymoa/analysis/domain/MeetingReviewItemRecord.kt` | 인용을 `@ElementCollection` EAGER SUBSELECT 로 갖는다 | 선택을 같은 방식으로 갖는다. 근거는 인용과 같다 — 검토본 애그리게이트는 조회·수정·확정이 늘 통째로 쓴다 |
| `src/main/resources/db/migration/V46__pro_34_meeting_results_and_project_knowledge.sql` | 검토 항목·인용 표 | `meeting_review_item_decisions` 를 인용 표 옆에 두고, 머리의 되돌리기 `DROP TABLE` 목록에 더한다 |
| `src/main/kotlin/com/heymoa/analysis/application/dto/DecisionChange.kt` | (신규) | `AssigneeChange`·`DueChange` 와 같은 자리의 선택 변경 |
| `src/main/kotlin/com/heymoa/analysis/application/dto/UpdateMeetingReviewItemCommand.kt` | 내용·포함·담당·기한 | 선택 변경 목록을 더한다 |
| `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/UpdateMeetingReviewItemRequest.kt` | 담당·기한 생략과 null 구분 | `decisions` 를 더하고 TSID·대상 중복을 `@AssertTrue` 로 본다 |
| `src/main/kotlin/com/heymoa/analysis/application/MeetingReviewSuggestionHandler.kt` | 노트의 최신 콜백을 읽어 항목별 제안을 모은다 | 같은 계산을 RELATIONS 결과를 받는 순수 함수로 떼어, 선택 검증과 확정이 같이 부른다 |
| `src/main/kotlin/com/heymoa/analysis/application/ReplacementTargetHandler.kt` | (신규) | 노트의 프로젝트에서 대체 대상 노드 내용·출처를 읽고, 하나라도 없으면 `check` |
| `src/main/kotlin/com/heymoa/project/application/dto/KnowledgeNodeOrigin.kt` | (신규) | `@QueryProjection` — 노드 ID·판·kind·내용·출처 노트 ID·제목·확정 시각·종료 시각 |
| `src/main/kotlin/com/heymoa/project/application/ProjectKnowledgeQueryDao.kt` | 지식 조회 | `nodeOrigins(projectId, itemIds)` 를 더한다 |
| `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectKnowledgeQueryDaoImpl.kt` | `nodeScope` 로 노드 범위를 정한다 | 같은 `nodeScope` 에 `notes` 조인으로 출처를 읽는 질의 하나 |
| `src/main/kotlin/com/heymoa/analysis/presentation/api/dto/MeetingReviewResponse.kt` | `TargetResponse(itemId, revision)` | 대체 대상 내용·출처, 두 제안의 `decision` |
| `src/main/kotlin/com/heymoa/project/presentation/api/dto/MeetingApprovalRequest.kt` | `endNodeIds` 와 원소 검사 둘 | 셋을 지운다 |
| `src/main/kotlin/com/heymoa/project/application/dto/ApproveMeetingReviewCommand.kt` | `endNodeIds` | 지운다 |
| `src/main/kotlin/com/heymoa/project/application/ApproveMeetingReviewHandler.kt` | 본문 노드를 끝내고, 없거나 끝났으면 `NODE_NOT_CURRENT` | 확정 근거의 제안과 저장된 `END` 로 끝낼 노드를 정하고, 끝난 노드는 건너뛰며, 없는 노드는 `check` |
| `src/main/kotlin/com/heymoa/project/domain/MeetingApprovalConflictReason.kt` | `NODE_NOT_CURRENT` 포함 넷 | 셋 |
| `src/test/kotlin/com/heymoa/analysis/presentation/api/MeetingAnalysisCallbackReaderTest.kt` | RELATIONS·EVALUATION 읽기 | SUMMARY 모양·짝·관계 키·RELATIONS 없음 거절 |
| `src/test/kotlin/com/heymoa/analysis/application/ReceiveMeetingAnalysisCallbackServiceIT.kt` | 대상이 프로젝트에 없으면 거절 | 할 일을 가리키는 `endsTarget`, SUMMARY 명제 참조 범위 |
| `src/test/kotlin/com/heymoa/agentcontext/application/GetInternalNoteContextServiceIT.kt` | 짝이 안 맞는 SUMMARY 문자열 | 짝이 맞는 문자열로 고친다 |
| `src/test/kotlin/com/heymoa/analysis/application/MeetingReviewSummaryFactoryTest.kt` | (신규) | Kotest. 짝 합치기·참조 풀기·관계 붙이기·못 푼 참조 |
| `src/test/kotlin/com/heymoa/analysis/presentation/api/MeetingReviewControllerApiTest.kt` | 검토 조회·추가·수정 | 요약 조회의 세 상태와 비멤버 404, 선택 형식 400 |
| `src/test/kotlin/com/heymoa/analysis/application/MeetingReviewServiceIT.kt` | 추가·동시성·비시작자·삭제 | 이슈·질문 담당, 선택 저장·CAS·거절·`edited` 유지·`APPLIED` 무영향 |
| `src/test/kotlin/com/heymoa/analysis/application/MeetingReviewSuggestionHandlerIT.kt` | 항목별 제안 모으기 | 대체 대상 내용·종료 시각 |
| `src/test/kotlin/com/heymoa/project/application/ApproveMeetingReviewServiceIT.kt` | 본문 `endNodeIds` 로 끝내고, 없는 노드는 409 | 저장된 `END` 로 끝내고, 제외 항목·`KEEP`·미선택은 안 끝내며, 끝난 노드는 건너뛴다. 이슈 담당은 할 일을 안 만든다 |
| `src/test/kotlin/com/heymoa/project/presentation/api/ApproveMeetingReviewControllerApiTest.kt` | 본문에 `endNodeIds` | 뺀다 |
| `src/test/kotlin/com/heymoa/analysis/presentation/api/MeetingReviewControllerDocsTest.kt` | 조회·추가·수정 문서화 | 요약 조회 성공·404, 선택 저장, 대상 내용 필드 |
| `src/test/kotlin/com/heymoa/analysis/presentation/api/MeetingReviewDocumentation.kt` | 검토 응답·요청 필드 | 대상 내용·`decision`·`decisions` 필드, 요약 응답 필드, `endNodeIds` 안내 문구 제거 |
| `src/test/kotlin/com/heymoa/project/presentation/api/ApproveMeetingReviewControllerDocsTest.kt` | 본문에 `endNodeIds` | 뺀다 |
| `src/test/kotlin/com/heymoa/support/docs/ExposedEnumContractTest.kt` | 노출 enum 목록 | `MeetingReviewSummaryStatus`·`MeetingSuggestionDecision` 을 못박는다 |

**요약 조립을 Factory 로 뗀다.** 서비스는 권한·원천 읽기만 하고, 조립은 DB 없이 도는 `MeetingReviewSummaryFactory`
가 맡는다. 이름은 같은 층의 `AnalysisCandidateLedgerSnapshotFactory` 를 따른다. 조립의 실패는 전부 불변식이라
Kotest 단위 테스트로 가지를 다 볼 수 있다.

**수신의 영역 사이 규칙은 리더에, 프로젝트 범위 규칙은 서비스에 둔다.** RELATIONS 없는 SUMMARY 성공과 관계 키
확인은 콜백 원문만으로 판정되니 `MeetingAnalysisCallbackReader.read` 의 `reject` 목록에 둔다. 명제 참조 범위는
보관 입력이 필요해 기존대로 `ReceiveMeetingAnalysisCallbackService` 의 `REFERENCE_OUT_OF_SCOPE` 가 본다 —
`MeetingSummaryResult` 가 `references` 를 내면 그 규칙이 그대로 문다.

**대체 대상 조회를 제안 계산에서 뗀다.** `MeetingReviewSuggestionHandler` 는 RELATIONS 결과만으로 도는 계산으로
두고, DB 에서 대상 내용을 읽는 일은 `ReplacementTargetHandler` 가 한다. 선택 검증과 확정은 대상 내용이 필요 없고,
대상 조회의 불변식 실패가 그 둘로 번지지 않는다.

**노드 출처 질의는 `ProjectKnowledgeQueryDao` 에 둔다.** 노드 범위(`nodeScope`)가 거기 한 벌 있고,
`ProjectKnowledgeRepository.findNode` 도 같은 범위다. 결과 타입은 `@QueryProjection` 클래스 하나를 그대로 쓴다.

**선택은 enum 하나로 저장하고 제안 종류별 허용 값은 서비스가 본다.** 응답은 필드마다 DocsTest 의 `enumValues`
로 부분 집합(대체 `END`·`KEEP`, 할 일 변경 `APPLIED`·`KEEP`)을 문서화한다.

## 순서

단계마다 바뀐 파일을 사용자에게 보여 주고 확인받은 뒤 다음 단계로 간다. 테스트는 코드 대신 무엇을 테스트했는지
목록으로 교차 확인한다.

### 1. SUMMARY 수신 검증과 AI 결과 거절 정리

- 바꾸는 것: `MeetingSummaryResultRequest`·`MeetingSummaryResult`·`MeetingSummaryRegion`, 리더의 SUMMARY 읽기와
  영역 사이 규칙 둘, `MeetingSummaryReader.summary`, `overview` 를 형식 있는 결과로, 거절 사유 셋,
  `targetsInProject` 의 `endsTarget` 규칙. `GetInternalNoteContextServiceIT.SUMMARY` 를 짝이 맞게 고친다
- 규칙 자리: 클러스터·문단 `ordinal` 집합 일치, 헤드라인·리드 번호 존재, 클러스터 없으면 헤드라인 null 은 DTO
  `@AssertTrue`. RELATIONS 없는 SUMMARY 성공과 관계 키 존재는 리더 `read` 의 `reject`
- SUMMARY DTO 는 서버가 기대지 않는 필드 규칙(공백·최솟값·빈 목록)을 두지 않고 `ordinal` 짝만 본다
- AI 결과 거절을 `AiResultInvalidException`(분석 요청 ID·깨진 불변식·깨진 필드 경로) 하나로 모은다. 회의·프로젝트
  사유 enum 을 불변식만 남기고, DTO 의 `message` 코드와 `rejectReasons`·`projectRejectReasons`·도메인별 예외 둘을
  지운다. 받은 결과는 검사해 400, 서버가 쓴 요청 본문과 저장한 callback 원문은 다시 읽다 실패하면 불변식 위반(500)이다.
  컨트롤러와 dispatch 가 분석 요청 ID 를 리더에 넘기고, 회의 접수 응답 거절은 `RequestMeetingAnalysisHandler` 가
  따로 잡아 규칙·경로를 남긴다. 필드 값과 Jackson 원래 메시지는 남기지 않는다
- 검증: `./gradlew test --tests '*MeetingAnalysis*' --tests '*ProjectAnalysis*' --tests '*ProjectSummary*' --tests 'GetInternalNoteContextServiceIT'` —
  거절 로그 한 줄에 분석 요청 ID·규칙·경로가 있고 값은 없는지, 저장본 재읽기 실패가 500 인지
- 되돌리기: 이 커밋만 revert 하면 수신이 SUMMARY 를 다시 건너뛴다

### 2. 회의 요약 조회

- 바꾸는 것: `MeetingReviewSummaryStatus`, `MeetingReviewSummary`, `MeetingReviewSummaryFactory`,
  `GetMeetingReviewSummaryService`, `MeetingReviewSummaryResponse`, 컨트롤러 `GET /summary`
- 조립: 명제 참조는 검토본 항목의 `originalProposalRef.proposalId` 로 푼다. 관계는 같은 콜백 RELATIONS 결과의
  `relations` 에서 (출발, 도착, 종류) 로 찾아 이름·이유·판정·근거를 붙인다. 상태가 `SUCCEEDED` 인데 검토본이
  없거나 참조가 안 풀리면 `check`
- 검증: `./gradlew test --tests 'MeetingReviewSummaryFactoryTest' --tests 'MeetingReviewControllerApiTest'` —
  세 상태, 비멤버 404, 확정한 노트가 확정 때 요청의 요약을 내는지
- 되돌리기: revert 로 경로가 사라진다. 1단계는 안 건드린다

### 3. 이슈·질문의 담당·기한

- 바꾸는 것: `MeetingReviewItem` 의 담당 허용 kind 규칙, 추가·수정 서비스가 그것을 부름, 거절 사유 이름
- 검증: `./gradlew test --tests 'MeetingReviewServiceIT' --tests 'ApproveMeetingReviewServiceIT' --tests 'MeetingReviewControllerApiTest'` —
  이슈·질문은 받고 결정은 400, 확정해도 할 일이 안 생기고 내부 지식 조회의 그 노드 담당·기한은 null
- 되돌리기: revert 로 끝난다. 이미 저장된 이슈 담당은 로컬 DB 에만 남는다

### 4. 제안 선택 저장

- 바꾸는 것: V46 에 `meeting_review_item_decisions`, `MeetingSuggestionDecision`, `ReviewDecision`,
  `MeetingReviewItem.decisions`, `MeetingReviewItemRecord` 매핑, `DecisionChange`, 명령·요청 DTO,
  `MeetingReviewSuggestionHandler` 의 순수 계산 분리, 수정 서비스의 선택 검증·저장·`edited` 판정, 거절 사유 둘,
  검토 응답의 `decision`
- 검증 규칙: `reject(대상이 그 항목의 현재 제안에 없음 to …, 제안 종류와 맞지 않는 값 to …) { MeetingReviewInvalidException(it) }`
- 검증: `./gradlew test --tests 'MeetingReviewServiceIT' --tests 'MeetingReviewSuggestionHandlerIT' --tests 'MeetingReviewControllerApiTest'` —
  다른 멤버가 같은 선택을 읽는지, 오래된 판 409, 없는 대상·맞지 않는 값 400, 대상 중복 400, 선택만 바꾸면
  `edited` 가 그대로이고 판은 오르는지, `APPLIED` 를 저장해도 할 일 판이 그대로인지. 기동이
  `ddl-auto: validate` 를 지나야 V46 과 매핑이 맞는 것이다
- 되돌리기: revert 하면 V46 체크섬이 달라져 로컬 DB 를 비우고 다시 띄운다. 테스트 DB 는 매번 새로 만든다

### 5. 대체 대상 내용

- 바꾸는 것: `KnowledgeNodeOrigin`, DAO `nodeOrigins`, `ReplacementTargetHandler`, 컨트롤러가 대상 내용을 응답
  조립에 넘김, `MeetingReviewResponse` 의 대상 필드
- 질의: 한 검토 조회의 대체 대상 ID 전부를 `nodeScope` 와 `notes` 조인 한 번으로 읽는다. 대상이 없으면 읽지 않는다
- 검증: `./gradlew test --tests 'MeetingReviewSuggestionHandlerIT' --tests 'MeetingReviewControllerApiTest' --tests '*ProjectKnowledge*'` —
  내용·출처 노트 제목·확정 시각이 나오고, 다른 확정이 끝낸 노드는 종료 시각이 나오는지
- 되돌리기: revert 로 끝난다. 읽기 경로다

### 6. 확정이 저장된 END 로 노드를 끝낸다

- 바꾸는 것: 확정 요청·명령에서 `endNodeIds` 제거, `ApproveMeetingReviewHandler` 가 확정 근거 RELATIONS 결과와
  포함 항목의 저장된 `END` 로 끝낼 노드를 정함, 이미 끝난 노드는 건너뜀, 없는 노드는 `check`, 로그의 종료 수를
  실제로 끝낸 수로, `NODE_NOT_CURRENT` 제거
- 검증: `./gradlew test --tests 'ApproveMeetingReviewServiceIT' --tests 'ApproveMeetingReviewControllerApiTest' --tests 'ApproveMeetingReviewServiceTest'` —
  `END` 대상만 끝나고 제외 항목·`KEEP`·미선택은 그대로, 다른 확정이 먼저 끝낸 노드가 있어도 확정이 성공하고
  처음 확정을 유지하는지, 같은 요청 재전송이 같은 결과인지
- 되돌리기: revert 로 본문 `endNodeIds` 가 돌아온다. 4단계의 저장된 선택은 쓰이지 않을 뿐 남는다

### 7. 문서화와 계약 생성

- 바꾸는 것: `MeetingReviewControllerDocsTest`·`MeetingReviewDocumentation` 에 요약 조회 성공·404, 선택 저장,
  대상 내용·`decision` 필드. `ApproveMeetingReviewControllerDocsTest` 본문. `ExposedEnumContractTest` 에 새 enum 둘
- 검증: `./gradlew clean openapi3` 뒤 `build/api-spec/openapi3.yml` 과 docs `origin/docs/pro-34/specs:contracts/specs/openapi3-server.yml`
  의 diff — 경로가 하나(`/summary`)만 늘고, 삭제된 경로가 없고, `MeetingApprovalRequest` 에서 `endNodeIds` 만
  빠지고, 검토 응답은 필드 추가뿐이어야 한다. spec 의 `docs/openapi.yaml` 제안과 필드 이름을 대조한다.
  `clean` 을 빼지 않는다
- 되돌리기: 생성물이라 revert 대상이 아니다. docs 미러는 `/moa:finalize APP-592` 가 옮기고, web 사본 갱신은
  APP-464 몫이다

## 마지막 관문

`./gradlew spotlessCheck build` 를 7단계까지 끝낸 뒤 한 번 통째로 돌린다. CI 가 PR 과 `dev` push 에서 같은 것을
돌지만(APP-532) APP → PRO 는 PR 없이 합치므로, **여기서 안 걸리면 PRO → `dev` PR 까지 아무 데서도 안 걸린다.**
결과를 읽은 뒤에 커밋·push 한다.

그다음 `/moa:finalize APP-592` 로 넘긴다. 계약 미러와 spec 수정분 반영이 거기서 한 흐름으로 간다.

## 안 하는 것

- heymoa-ai 쪽 SUMMARY 출력 확인. 서버 수신이 엄격해지므로 server·ai pro-34 를 같은 시점에 병합해야 하고, 그
  확인은 pair 검증 몫이다. 이 레포에서 실제 AI 를 부르는 테스트는 두지 않는다
- 챗봇 노트 맥락이 SUMMARY 의 주제·문단을 더 읽게 바꾸는 것. `overview` 가 형식 있는 결과를 쓰게만 한다
- `MeetingReviewResponse.kt` 한 파일에 응답 클래스가 여럿 있는 구조를 나누는 것. 이번에 더하는 대상 필드는 그
  구조를 따르고, 새 요약 응답만 새 파일에 둔다
- 요약 재생성, 그래프 좌표, 선택 이력, 확정 뒤 이슈 담당 수정 API (spec 「범위 밖」)
