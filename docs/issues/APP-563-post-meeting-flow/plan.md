# 회의 뒤 분석 흐름의 서버 계기와 이력 — 구현 순서

- 이슈: [APP-563](https://linear.app/minswon/issue/APP-563)
- spec: docs `origin/docs/app-563/post-meeting-flow:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-563/spec.md` @ `9dc01c4`
- 프로젝트 브랜치: `pro-34/회의-결과-확정과-프로젝트-연결` ← `dev`
- APP 브랜치: `feat/app-563/post-meeting-flow` ← `pro-34/회의-결과-확정과-프로젝트-연결`
- 병합: APP → PRO 는 `merge-worktree.sh` squash, PRO → `dev` 는 rebase (프로젝트 마감 때 PR 하나)
- 검증: `./gradlew spotlessCheck build`

heymoa-server `pro-34` 에는 회의 분석 요청·콜백·검토본·확정 코드가 단계별로 있지만 이어 부르는 곳이 없고, 회의 뒤 분석은 여전히
구형 `AnalysisJob` lane 이 만든다. 이 작업이 끝나면 화자 분리가 끝난 순간부터 분석 요청 → 검토본 → 저장(확정) → 재점검 → 승인 지식
편입이 서버 안에서 이어지고, 사람은 검토에서 고치고 저장만 한다. 담당·기한은 문자열이 아니라 사람·회의 라벨·날짜로 바뀌고,
검토 수정과 관계 종료가 이력으로 남는다. 구형 분석을 새로 만드는 경로는 사라진다.

spec 은 이 plan 을 쓰는 동안 코드 대조와 heymoa-ai 세션과의 경계 확인으로 세 번 고쳤다(`71605a1` → `4464d26` → `a1a4a2a` → `9dc01c4`, Linear ③ 댓글). 아래 검토 결과는 고친
spec 기준이다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋난 곳은 spec 을 고쳐 맞췄다. docs `contracts/specs/openapi3-server.yml` @ `d900ce8`(spec 브랜치와 같다)의 `/v1/notes/{noteId}/approval` 요청은 `comparison`·`relations`·`updates`·`additions` 를 받고, `assigneeText`·`dueText` 문자열이 `MeetingApprovalRequest`·`MeetingReviewResponse`·`Add`/`UpdateMeetingReviewItemRequest`·`ActionContextResponse`·`ProjectKnowledge{List,Detail,Relations}Response`·`ProjectComparisonSucceededCallback` 에 있다 — 전부 이번에 바뀐다. `openapi3-ai.yml` @ `d900ce8` 에는 `MeetingAnalysisRegion` 의 SUMMARY 가 이미 있고 서버 enum(`MeetingAnalysisRegion.kt:3`)만 비어 있다. 회의 분석 결과의 담당·기한·충돌, 요청의 분석 기준 날짜·`approvalVersion`·참여자 목록, 재점검 입력 모양은 아직 계약에 없고 heymoa-ai 소유라 APP-569 가 정한다 — 8단계가 그 계약을 기다린다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 에 잰 숫자가 없다. 상한·주기·재요청 횟수는 spec 이 정책 설정으로 두고 값을 열린 질문에 남겼으므로 `application.yml` 에 잠정값을 두고 흐름 상태 지표로 잰다. spec 이 댄 코드 사실은 열어서 확인했다: dispatch 핸들러 두 개는 `src/main` 호출자가 0, `ReceiveDiarizationResultService` 는 이벤트를 안 낸다, `ReadMeetingApprovalBasisHandler` 는 비교 요청 본문을 다시 만들어 대조한다, `ReceiveProjectComparisonCallbackService` 는 저장만 하고 적용하지 않는다, `source_snapshot` 은 화자 지정·참여자까지 담는다(`MeetingAnalysisSource.kt`) |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 확인했다. 구형 lane 은 main 8개와 테스트 7개(`RequestAnalysisServiceIT`·`AnalysisDispatchHandlerTest`·`PersistAnalysisResultServiceIT`·`RetryStaleAnalysisJobsServiceIT`·`AnalysisControllerDocsTest`·`AnalysisCallbackControllerDocsTest`·`AnalysisAcceptanceTest`)와 `InternalTokenAuthenticationFilterTest` 의 콜백 경로다. `AnalysisJob`·`AnalysisJobQueryDao` 는 `GET …/analyses/latest`·`GetInternalNoteContextService`·`InternalAgentContextQueryDaoImpl` 이 읽어 남는다. `AnalysisProperties.ai` 는 채팅·요약·비교·회의 분석이 같이 써서 `watchdog` 만 뺀다. 확정 쪽은 `ApproveMeetingReviewServiceIT`·`ApproveMeetingReviewControllerApiTest`·`…DocsTest`·`ReadMeetingApprovalBasisHandlerIT`·`CaptureProjectComparisonRequestServiceIT`·`ProjectComparisonReadyExchangeIT`·`MeetingApprovalStorageIT`·`ProjectAnalysisCallbackControllerDocsTest` 가 바뀐 계약에 맞춰 다시 쓰인다. 검토본 생성은 `MeetingReviewControllerApiTest`·`…DocsTest`·`MeetingReviewServiceIT` 가 공개 생성 경로에 기대고 있다. heymoa-ai 의 strict 파서 네 곳(action-context·지식 조회·비교 결과·프로젝트 입력)이 담당·기한 모양 변경에 걸린다 — APP-569 가 같은 `pro-34` 병합에서 맞춘다. 마이그레이션은 `origin/dev` 최댓값이 `V45` 이고 `V46` 은 `pro-34` 에만 있어 새 번호 없이 `V46` 을 고친다(APP-570 선례) |
| 되돌리기 | 복구 비용은 얼마인가 | `pro-34` 가 `dev` 에 들어가기 전이라 운영 데이터가 없다. 단계마다 커밋 revert 로 되돌리고, `V46` 을 고친 커밋을 되돌리면 이미 그 스키마로 띄운 로컬 DB 는 Flyway 체크섬이 어긋나 비워야 한다. 병합 뒤 되돌릴 수 없는 지점은 spec 「실패와 되돌리기」 그대로다 — 운영에서 편입이 쌓인 뒤의 스키마 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | spec 을 고치며 사용자가 정한 것: 확정 대조에서 화자 정보 제외, `SOURCE_CHANGED` 뒤 복구 없음, 구형 `analysis_jobs` 노트는 대상 아님, 기한은 어디서나 날짜, 담당은 승인 항목·AI 계약까지 구조화(라벨 우선 화자 id, 참여자 목록 한정, 담당과 미정 후보 모두 이름 원문 폐기, 확정 때 계정·임시 참여자로 풀이, 안 풀리면 회의 라벨로 조회 때 풀이, 담당 지정과 화자 지정 분리), 재점검의 이전 항목 담당·기한 수정. spec 에 남은 열린 질문 셋(상한 값, `SOURCE_CHANGED` 빈도, 부분 편입)은 구현을 막지 않는다 — 값은 설정 잠정값으로, 나머지는 관측으로 둔다 |

**spec 이 정하지 않아 여기서 정한 자리.**

- 담당 값은 `analysis/domain` 의 임베더블 하나로 둔다. `project` 가 이미 `analysis.domain` 을 가져다 쓰고(3곳) 반대 방향은 없다. 검토 항목과
  승인 항목이 같은 칼럼 묶음(종류·계정·임시 참여자·노트·라벨)을 쓰고, 검토 항목은 노트 칼럼을 비운다.
- 확정 때 풀린 담당은 `MeetingApproval` 의 원소 모음(`meeting_approval_assignees`)에 남긴다. `meeting_approval_items` 는 승인 항목 id 가
  필수라 편입 전에 쓸 수 없다.
- 재점검 결과가 판정 완료 규칙이나 참조 검증을 어기면 콜백 원문을 저장하고 편입만 하지 않는다. 지금 `CLAIM_OUT_OF_SCOPE` 처럼 4xx 로
  던지면 원문이 롤백돼 spec 의 "원문은 그 요청 행에 남는다"를 못 지킨다. 그래서 적용 전에 규칙을 먼저 검사하고 통과할 때만 적용한다.
- 승인 판 경합으로 편입하지 않은 재점검은 AFTER_COMMIT 에서 새 요청을 만든다. 횟수는 그 노트의 COMPARISON 요청 행 수로 센다.

## 건드리는 것

경로는 `src/main/kotlin/com/heymoa/` 아래다. 테스트는 각 단계에 적는다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `analysis/application/EndMeetingService.kt` | 회의 종료 + `AnalysisJob` 생성 + `NoteMeetingEndedEvent` | `AnalysisJob` 생성만 뺀다 |
| `analysis/presentation/api/AnalysisController.kt` | 회의 종료·구형 요청·`analyses/latest` | 구형 요청과 `dispatchAsync` 호출을 뺀다 |
| `analysis/application/{RequestAnalysisService,AnalysisDispatchHandler,PersistAnalysisResultService,RetryStaleAnalysisJobsService}.kt`, `analysis/presentation/api/AnalysisCallbackController.kt`, `analysis/infra/AnalysisWatchdogScheduler.kt` | 구형 lane | 삭제 |
| `analysis/infra/ai/{AnalysisProperties,HeymoaAiApi}.kt` | `watchdog`·`/internal/v1/analyses` 포함 | 둘을 뺀다 |
| `src/main/resources/db/migration/V46__pro_34_meeting_results_and_project_knowledge.sql` | PRO-34 통합 스키마 | 담당·기한 칼럼, 검토 항목 이력 표, 확정 기록의 판·풀이·편입 시각, 관계 종료 두 칼럼 |
| `analysis/domain/TaskAssignee.kt`·`TaskAssigneeKind.kt` | (신규) | 담당 임베더블과 종류 |
| `analysis/application/ResolveTaskAssigneeHandler.kt`·`TaskAssigneeQueryDao.kt`, `analysis/infra/persistence/TaskAssigneeQueryDaoImpl.kt` | (신규) | 노트별 라벨 → 참여자 → 계정·임시 참여자와 표시 이름 풀이. 여러 노트를 한 번에 푼다 |
| `analysis/domain/{MeetingReviewItem,MeetingReviewItemRecord,MeetingReview}.kt` | `assigneeText`·`dueText`, 행 덮어쓰기 | 담당·기한 값, 수정마다 이력 행 |
| `analysis/domain/MeetingReviewItemRevision.kt`·`MeetingReviewItemOrigin.kt` | (신규) | 검토 항목 이력 행(`ApprovedKnowledgeItemRevision` 과 같은 방식) |
| `analysis/application/{AddMeetingReviewItemService,UpdateMeetingReviewItemService,ReadActionContextService}.kt`, `analysis/presentation/api/dto/{AddMeetingReviewItemRequest,UpdateMeetingReviewItemRequest,MeetingReviewResponse,ActionContextResponse}.kt` | 문자열 담당·기한 | 담당·기한 값, 응답은 풀린 사람·표시 이름 또는 라벨 원문, 원본 판과 최신 판 |
| `analysis/domain/MeetingAnalysisRegion.kt`, `analysis/presentation/api/MeetingAnalysisCallbackReader.kt` | RELATIONS·EVALUATION | SUMMARY 수신 |
| `analysis/application/CreateMeetingReviewService.kt` | 공개 생성(시작자·종료 검사) | `CreateMeetingReviewHandler` 로 바꿔 성공 콜백 트랜잭션이 부른다 |
| `analysis/application/ReceiveMeetingAnalysisCallbackService.kt` | 콜백 저장 | 성공이면 같은 트랜잭션에서 검토본 생성 |
| `analysis/presentation/api/MeetingReviewController.kt` | 생성 POST 포함 | 생성 POST 를 뺀다 |
| `diarization/application/ReceiveDiarizationResultService.kt`, `diarization/application/event/DiarizationSucceededEvent.kt` | 이벤트 없음 / (신규) | `SUCCEEDED` 저장 트랜잭션에서 이벤트 |
| `analysis/application/StartMeetingAnalysisHandler.kt`·`RequestMeetingAnalysisOnDiarization.kt` | (신규) | 시스템 경로 요청 보관·전송(요청자는 `Note.meetingStartedById`), 구형 노트 제외, 순차 규칙 / AFTER_COMMIT 리스너 두 개(화자 분리 성공, 잡 없는 회의 종료) |
| `analysis/application/{CaptureMeetingAnalysisRequestHandler,ReadMeetingAnalysisSourceHandler}.kt` | 요청자 멤버 검사를 안에서 한다 | 권한 검사와 읽기를 떼어 시스템 경로가 읽기만 부른다 |
| `analysis/infra/ai/MeetingAnalysisPayloadFactory.kt` | 참여자 우선 화자 id, 원본 대조 | 라벨 우선 화자 id, 화자 정보를 뺀 원본 대조 |
| `analysis/infra/MeetingFlowScheduler.kt`·`MeetingFlowProperties.kt`, `analysis/application/SweepMeetingFlowService.kt`·`MeetingFlowQueryDao.kt`, `analysis/infra/persistence/MeetingFlowQueryDaoImpl.kt` | (신규) | 킥+스위퍼, 상한·주기·배치·재요청 횟수 설정, 흐름 상태 판정 질의 |
| `project/presentation/api/dto/MeetingApprovalRequest.kt`·`MeetingApprovalResponse.kt`, `project/application/dto/ApproveMeetingReviewCommand.kt` | 관계·효과 포함 | 요청 ID·검토본 ID·검토본 판 |
| `project/application/{ReadMeetingApprovalBasisHandler,RecordMeetingApprovalHandler,ApproveMeetingReviewHandler}.kt`, `analysis/application/ReadMeetingRelationsReadinessHandler.kt` | 비교 본문 대조, 확정과 적용을 한 트랜잭션 | 원본 대조·동결·확정 기록·담당 풀이만. 적용은 떼어 낸다. 준비 판정 Handler 는 흐름 상태 판정으로 대체하고 삭제 |
| `project/domain/MeetingApproval.kt` | 판 필수·편입 개념 없음 | 검토본 판, 풀린 담당 모음, 편입 때 채우는 판·시각 |
| `project/application/IntegrateMeetingApprovalHandler.kt`·`StartMeetingRecheckHandler.kt` | (신규) | `ApproveMeetingReviewHandler.Approval` 을 옮긴 편입 적용 / 확정 커밋 뒤 COMPARISON 보관·전송 |
| `project/application/ReceiveProjectComparisonCallbackService.kt` | 저장·검증만 | 저장 뒤 규칙 검사 → 편입 또는 연결 실패, 판 경합이면 재요청 |
| `project/infra/ai/{ProjectComparisonRequestWriter,ProjectComparisonRequestReader,ProjectAnalysisProjectInput,ProjectComparisonApprovalReader}.kt`, `project/presentation/api/dto/{ProjectComparisonResultRequest,ProjectComparisonReferenceRequest}.kt` | 승인 원본 전체 입력, 문자열 담당·기한 | APP-569 계약 모양 |
| `project/domain/{ApprovedKnowledgeItem,ApprovedKnowledgeItemRevision,ApprovedKnowledgeItemValues,ApprovedKnowledgeRelation}.kt`, `project/application/dto/ProjectApprovalEffects.kt` | 문자열 담당·기한, `retire()` 가 플래그만 | 담당·기한 값, `retire(endedAt, approvalId)` |
| `project/application/WriteApprovedKnowledgeItemHandler.kt` | `retire()` 호출 | `Clock` 과 확정 기록 id 를 넘긴다 |
| `project/infra/persistence/ProjectKnowledgeQueryDaoImpl.kt`, `project/presentation/api/{ProjectKnowledgeController.kt,dto/*Knowledge*Response.kt}`, `project/application/ListApprovedKnowledgeItemRevisionsService.kt` | 문자열 담당, 종료 시각 없음 / (신규) | 담당 풀이·표시 이름, `currentOnly=false` 종료 시각, 항목 revision 목록 내부 GET |
| `analysis/domain/MeetingFlowStatus.kt`, `analysis/presentation/api/MeetingFlowController.kt`, `analysis/application/{GetMeetingFlowStatusService,RequestMeetingAnalysisAgainService,RequestMeetingRecheckAgainService,ReadMeetingFlowStatusHandler}.kt`, `analysis/infra/MeetingFlowMetrics.kt` | (신규) | 흐름 상태 조회, 실패 두 상태의 재요청, 상태별 노트 수 |
| `agentcontext/application/GetInternalNoteContextService.kt`, `agentcontext/infra/persistence/InternalAgentContextQueryDaoImpl.kt` | 구형 결과 | spec 「챗봇 노트 맥락」 표대로 원천을 고르고 승인 전 표시, 분석 여부에 검토본 포함 |
| `src/main/resources/application.yml` | `analysis.watchdog` | 빼고 흐름 스케줄러 블록을 더한다 |
| `src/test/kotlin/com/heymoa/support/docs/ExposedEnumContractTest.kt` | 노출 enum 목록 | `MeetingAnalysisRegion` SUMMARY, `TaskAssigneeKind`·`MeetingReviewItemOrigin`·`MeetingFlowStatus` |
| `src/test/kotlin/com/heymoa/support/fixture/Fixtures.kt` | 검토본·승인 항목 조각 없음 | 검토본과 승인 항목 조각을 더한다. 테스트마다 저장 헬퍼를 만들지 않기 위해서다 |

## 순서

8단계만 heymoa-ai 계약(APP-569 의 `openapi3-ai.yml`)을 기다린다. 1~7 은 계약과 무관하게 먼저 간다. 계약이 늦으면 7 까지
합치고 멈춘다.

### 1. 구형 분석 생성 경로 제거

- 바꾸는 것: 위 표의 구형 lane 파일을 지우고 `EndMeetingService` 의 `AnalysisJob` 생성, `AnalysisController` 의 구형 요청과
  `dispatchAsync`, `AnalysisProperties.watchdog`·`application.yml` 블록, `HeymoaAiApi.createAnalysis` 를 뺀다. 구형 lane 테스트를 지우고
  `InternalTokenAuthenticationFilterTest` 의 콜백 경로를 남은 내부 경로로 바꾼다. `AnalysisAcceptanceTest` 는 회의 종료와 `analyses/latest`
  읽기만 남긴다
- 검증: `./gradlew test --tests '*Analysis*' --tests '*EndMeeting*' --tests '*InternalToken*' --tests '*InternalNoteContext*'` — 회의
  종료가 `analysis_jobs` 행을 만들지 않고, 저장된 구형 결과는 `analyses/latest` 와 챗봇 맥락에서 그대로 읽힌다
- 되돌리기: revert 로 끝난다

### 2. 담당·기한 값과 화자 풀이

- 바꾸는 것: `TaskAssignee`·`TaskAssigneeKind` 와 기한 `LocalDate`, `ResolveTaskAssigneeHandler` 와 질의 DAO. 풀이는 한 라벨의 발화가
  라벨 지정·발화별 지정을 거쳐 모두 같은 참여자로 모이면 그 참여자의 계정 또는 임시 참여자, 아니면 풀리지 않음이다. 표시 이름은
  `NoteParticipantHandler` 가 만드는 이름을 쓴다. 호출자는 아직 없다
- 검증: `./gradlew test --tests 'ResolveTaskAssigneeHandlerIT'` — 라벨 지정만, 발화별 지정으로 나뉨, 「참석자 중에 없음」, 미지정,
  임시 참여자가 계정과 이어진 경우, 여러 노트를 한 번에 푸는 경우
- 되돌리기: revert 로 끝난다. 호출자가 없다

### 3. 검토 항목 담당·기한과 수정 이력

- 바꾸는 것: `V46` 의 `meeting_review_items` 문자열 칼럼을 담당·기한 칼럼으로 바꾸고 `meeting_review_item_revisions` 를 더한다. 항목
  추가·수정·생성이 이력 행을 쓰고, 조회는 원본 판과 최신 판을 싣는다. 요청 DTO 는 담당으로 사람(계정·임시 참여자)과 없음을 받고,
  회의 라벨은 AI 가 낸 값으로만 생긴다. 응답·action-context 는 2단계로 풀어 사람이면 종류·id·표시 이름, 아니면 라벨 원문을 싣는다
- 검증: `./gradlew test --tests '*MeetingReview*' --tests '*ActionContext*'` — 고친 뒤 이력에 두 판이 남는지, CAS 충돌이 이력을 안 남기는지,
  라벨 담당이 화자 지정 뒤 사람으로 나오는지, 사람 담당이 화자 지정에 따라 안 바뀌는지
- 되돌리기: revert 로 끝난다. 운영 데이터가 없다

### 4. SUMMARY 수신과 성공 콜백의 검토본 생성

- 바꾸는 것: `MeetingAnalysisRegion` 에 SUMMARY 를 더하고 콜백 리더가 받는다. `CreateMeetingReviewService` 를 Handler 로 바꿔
  `ReceiveMeetingAnalysisCallbackService` 가 성공 저장 트랜잭션에서 부른다(이미 있으면 유지). 공개 생성 POST 와 그 문서화 테스트를
  지우고, 검토본이 필요한 테스트는 `Fixtures` 의 검토본 조각을 쓴다
- 검증: `./gradlew test --tests '*MeetingAnalysisCallback*' --tests '*MeetingReview*' --tests 'ExposedEnumContractTest'` — 성공 콜백 한 번에
  검토본이 생기고, 같은 콜백 재전달이 검토본을 둘 만들지 않고, 실패 콜백은 검토본을 만들지 않는다
- 되돌리기: revert 로 끝난다

### 5. 화자 분리 완료 계기와 킥+스위퍼

- 바꾸는 것: `DiarizationSucceededEvent`, AFTER_COMMIT 리스너 둘, `StartMeetingAnalysisHandler`(구형 `analysis_jobs` 노트 제외, 최신 요청이
  종결 전이면 건너뜀, 요청 영역 셋), 읽기와 권한 검사를 뗀 `ReadMeetingAnalysisSourceHandler`, 라벨 우선 화자 id. 스케줄러는
  `TranscriptAnalysisPublishScheduler` 의 킥+tick 을 따르고 요청 행 없는 노트와 runId 가 빈 요청 행을 배치 상한까지 보낸다. 전송 실패는
  WARN 을 남기고 다음 주기로 넘긴다
- 검증: `./gradlew test --tests 'StartMeetingAnalysisHandlerIT' --tests 'SweepMeetingFlowServiceIT' --tests '*Diarization*'` — `MockWebServer`
  의 `takeRequest()` 로 화자 분리 성공 뒤 요청이 한 번 나가는지, 잡이 없는 회의 종료에도 나가는지, 구형 행이 있는 노트는 안 나가는지,
  전송 실패 뒤 스위퍼가 같은 요청 ID 로 다시 보내는지, 라벨 발화의 화자 id 가 지정 뒤에도 라벨인지
- 되돌리기: revert 로 끝난다. 스케줄러는 설정으로도 끈다

### 6. 관계 종료 이력과 승인 항목 revision 조회

- 바꾸는 것: `V46` 관계 표에 종료 시각·종료시킨 확정 기록을 더하고 `retire` 가 채운다. `GET …/knowledge/relations` 의 `currentOnly=false`
  응답에 종료 시각을 싣고, 항목 revision 목록 내부 GET 을 `ProjectKnowledgeController` 에 더한다. 권한·판 고정은
  `ReadProjectKnowledgeHandler.requireProject` 를 쓴다
- 검증: `./gradlew test --tests 'ProjectKnowledgeControllerApiTest' --tests '*WriteApprovedKnowledge*'` — 결정이 대체된 뒤 끝난 관계와 종료
  시각이 나오고, revision 목록이 이전 판을 돌려주며, 판이 다르면 409 다
- 되돌리기: revert 로 끝난다

### 7. 챗봇 노트 맥락 전환

- 바꾸는 것: `GetInternalNoteContextService` 가 spec 표의 네 경우로 원천을 고른다. `overview` 는 최신 성공 결과의 SUMMARY 문장,
  `actionItems`·`decisions` 는 검토본 최신 판(확정 뒤 동결 판)의 포함 항목이고 담당은 2단계로 풀어 쓴다. 승인 전 여부 필드를 더하고
  `InternalAgentContextQueryDaoImpl` 의 분석 여부가 검토본을 포함한다
- 검증: `./gradlew test --tests 'GetInternalNoteContextServiceIT' --tests 'InternalAgentContextControllerDocsTest'` — 구형만 있는 노트, 분석 전,
  확정 전(승인 전 표시), 확정 뒤, 둘 다 있는 노트
- 되돌리기: revert 로 끝난다

### 8. heymoa-ai 경계 필드 맞추기 — APP-569 계약 뒤

- 전제: docs `openapi3-ai.yml` 에 APP-569 가 분석 요청의 날짜·`approvalVersion`·참여자 목록, 회의 분석 결과의 담당·기한·후보·충돌,
  재점검 입력(승인 원본 전체 제거, 사람 수정 표시, 풀린 담당, 참여자 목록)과 결과의 담당·기한 모양을 올린 뒤에 시작한다
- 바꾸는 것: 요청 보관 때 `Asia/Seoul` 날짜·`approvalVersion`·참여자 목록을 싣는다. 콜백 리더가 담당·기한·후보·충돌을 받고,
  수신 때 담당과 미정 후보의 화자 참조가 요청 `speakers` 에, 사람 참조가 참여자 목록에, 충돌 대상이 실재하는 승인 revision 에 있는지 대조한다. 검토본
  1판이 AI 의 확정 담당·기한을 쓴다. `V46` 승인 항목·이력의 문자열 칼럼을 담당·기한으로 바꾸고 지식 조회 응답에 풀린 담당과 표시 이름을
  싣는다. `ProjectAnalysisProjectInput`·비교 결과 DTO 를 계약 모양으로 바꾼다
- 검증: `./gradlew test --tests '*MeetingAnalysis*' --tests '*ProjectComparison*' --tests '*ProjectSummary*' --tests '*ProjectKnowledge*'` —
  `takeRequest()` 본문을 계약 예시와 대조하고, 재전달 본문의 날짜가 안 바뀌며, 범위 밖 담당 참조가 거절된다
- 되돌리기: revert 로 끝난다. heymoa-ai 쪽 같은 커밋과 짝이라 한쪽만 되돌리면 병합 뒤 422/400 이 난다

### 9. 확정 축소와 재점검 요청

- 바꾸는 것: 확정 요청을 요청 ID·검토본 ID·검토본 판으로 줄인다. `ReadMeetingApprovalBasisHandler` 는 시작자·종료 → 최신 분석 요청
  성공 → 화자 정보를 뺀 원본 대조(`SOURCE_CHANGED`, WARN 로그) → 검토본 판 CAS 만 한다. `RecordMeetingApprovalHandler` 가 동결·확정
  기록·담당 풀이(2단계)를 한 트랜잭션에 쓰고, 승인 항목·관계·판은 안 쓴다. `ApproveMeetingReviewHandler` 의 적용부를
  `IntegrateMeetingApprovalHandler` 로 옮기고 `ReadMeetingRelationsReadinessHandler` 를 지운다. 확정 커밋 뒤 `StartMeetingRecheckHandler` 가
  COMPARISON 을 보관·전송하고, 스위퍼가 재점검 요청 없는 확정과 runId 가 빈 재점검 요청을 다시 본다
- 검증: `./gradlew test --tests '*Approv*' --tests '*ProjectComparison*' --tests 'SweepMeetingFlowServiceIT'` — 항목을 고친 뒤 저장이 통과하고,
  화자 이름만 바꾼 뒤 저장이 통과하고, 발화가 바뀌면 `SOURCE_CHANGED`, 같은 요청 재전송은 같은 결과, 저장 뒤 COMPARISON 이 한 번 나가고
  승인 판이 안 오르며, 라벨을 지정하지 않은 담당은 회의 라벨로 풀이에 남는다
- 되돌리기: revert 로 끝난다

### 10. 재점검 편입

- 바꾸는 것: `ReceiveProjectComparisonCallbackService` 가 원문 저장 뒤 판정 완료 규칙·참조·담당 범위를 먼저 검사하고, 통과하면
  `IntegrateMeetingApprovalHandler` 로 추가·갱신·관계를 적용해 확정 기록에 판·시각·검토→승인 매핑을 채운다. 새 승인 항목의 담당·기한은
  확정 기록의 풀이와 동결 판에서 가져온다. 이전 항목의 담당·기한 갱신은 새 revision 이다. 규칙 위반은 편입 없이 커밋하고, 승인 판
  경합은 AFTER_COMMIT 에서 새 판으로 재요청하되 설정 횟수를 넘으면 멈춘다
- 검증: `./gradlew test --tests '*ProjectComparison*' --tests '*IntegrateMeetingApproval*' --tests '*MeetingApprovalStorage*'` — 성공 콜백 뒤
  편입과 판 +1, 규칙 위반 콜백은 원문만 남고 편입이 없음, 경합이면 새 요청 행과 횟수 상한, 늦게 온 옛 요청 콜백은 편입하지 않음,
  대체된 관계에 종료 시각이 찍힘
- 되돌리기: revert 로 끝난다

### 11. 흐름 상태 조회·재요청·지표와 인수 테스트

- 바꾸는 것: `MeetingFlowStatus` 와 판정 Handler(spec 표 순서 그대로), 공개 조회 GET 과 분석 실패·연결 실패 재요청 POST 둘(회의
  시작자만, 해당 상태에서만), 상태별 노트 수 게이지. 문서화 테스트와 `ExposedEnumContractTest`. `support/acceptance/` 에 흐름 단계를
  더하고 인수 테스트 하나로 회의 종료 → 화자 분리 성공 흉내 → 분석 콜백 → 항목 수정 → 저장 → 재점검 콜백 → 완료를 잇는다
- 검증: `./gradlew test --tests '*MeetingFlow*' --tests 'MeetingFlowAcceptanceTest'` — 여덟 상태가 판정 순서대로 나오고, 늦은 콜백이 상태를
  되돌리지 않으며, 실패 상태가 아니면 재요청이 거절된다
- 되돌리기: revert 로 끝난다

### 12. 계약 생성과 대조

- 바꾸는 것: `./gradlew clean openapi3` 로 계약을 만들고 docs `contracts/specs/openapi3-server.yml` 과 diff 한다. 없어진 경로 둘, 확정 요청
  축소, 담당·기한 모양, 흐름 상태·재요청 경로, revision 목록, 관계 종료 시각 외의 차이가 없어야 한다. 미러 복사는
  `/moa:finalize APP-563` 이 옮긴다 — PRO-44·45 때처럼 한 미러 파일을 여러 이슈가 덮으므로 합친 트리에서 생성한 것을 옮긴다
- 검증: 위 diff. `clean` 을 빼지 않는다 — 지운 구형 경로가 되살아난다
- 되돌리기: 생성물이라 revert 대상이 아니다

## 마지막 관문

`./gradlew spotlessCheck build` 를 12단계까지 끝낸 뒤 한 번 통째로 돌린다. APP → PRO 는 PR 없이 합치므로 여기서 안 걸리면
PRO → `dev` PR 까지 아무 데서도 안 걸린다.

그다음 둘을 손으로 본다. 테스트는 `test` 프로파일만 띄우므로 `application-prod.yml` 에 흐름 스케줄러 설정이 빠져도 초록불이다 —
prod 설정에 새 블록이 기본값으로 뜨는지 읽는다. 로컬에서 서버와 MockWebServer 대신 가짜 AI 응답기를 붙여 회의 하나를 끝까지 돌려
로그만으로 요청·콜백·편입을 따라갈 수 있는지 본다(rule `logging` 의 외부 호출 경계).

## 안 하는 것

- heymoa-ai 의 판정·색인·`openapi3-ai.yml` 반영 — [APP-569](https://linear.app/minswon/issue/APP-569)
- 검토·저장 화면, 흐름 상태·미지정 화자 표시 — [APP-464](https://linear.app/minswon/issue/APP-464)
- 세 서비스를 함께 띄우는 통합 테스트 공간과 화자 분리 흉내 장치 — PRO-34 밖
- 운영 DB 에서 구형 행 없이 끝난 노트 수 세기와 구형 결과 백업 — 배포 전 확인이라 PRO-34 출시 단계(docs `rollout.md` 진입 조건)에서 한다
- 상한·주기·재요청 횟수의 실측값 — spec 열린 질문. 설정 잠정값으로 두고 dev 회의에서 잰다
- `SOURCE_CHANGED` 뒤 복구 경로 — spec 이 두지 않기로 했다. 거절 로그로 빈도만 본다
- 확정 뒤 재수정·재확정 — APP-462 결정 유지
