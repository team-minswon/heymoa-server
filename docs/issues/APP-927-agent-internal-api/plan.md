# 에이전트용 내부 읽기·쓰기 경로와 턴 노트 상태 — 구현 순서

- 이슈: [APP-927](https://linear.app/minswon/issue/APP-927)
- spec: docs `docs/app-927/agent-internal-api:projects/PRO-56-인앱-에이전트-도구와-컨텍스트/spec/APP-927/spec.md` @ `39c649a`
- 프로젝트 브랜치: `pro-56/인앱-에이전트-도구와-컨텍스트` ← `dev`
- APP 브랜치: `feat/app-927/agent-internal-api` ← `pro-56/인앱-에이전트-도구와-컨텍스트`
- 병합: APP → PRO는 squash(PR 없이 `merge-worktree.sh`, PRO 워크트리 `.worktrees/pro-56`에서), PRO → `dev`는 rebase PR. 둘 다 아래 마지막 관문을 통과한 뒤
- 검증: `./gradlew spotlessCheck build`

이 레포의 `docs-layout` 규칙은 plan을 `docs/superpowers/plans/`에 두라고 하지만, 하네스 레지스트리의 `MOA_PLAN_PATH`(`docs/issues/APP-{n}-{slug}/plan.md`)를 따른다. `picking-up-an-issue`가 이 경로에서 plan을 찾는다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 공개 경로·DTO는 바꾸지 않고 `/internal/**`만 더한다(web 사본은 `/internal/**`를 지우므로 영향 없음). `openapi3-ai.yml`의 `noteStates`·`requestedAt`은 ai 원본이고 APP-928 spec `251b450`과 모양이 같다. 확인한 것: `AgentChatMessageApiRequest`·`ResumeApprovalApiRequest`의 지금 필드, `ResolveToolApprovalRequest.decision`(`APPROVED\|REJECTED`). spec 표의 할 일 경로는 실제로 `/v1/workspaces/{workspaceId}/projects/{projectId}/tasks`다(spec은 `…`로 줄여 적었다). 거울 경로는 이 실제 경로를 따른다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec에는 실측 수치가 없다. 상한 값은 사용자 결정으로 정했다: 일괄 쓰기 50건, 메일 요청자당 하루 30회. R1 필터의 성능은 **표본을 열지 못했다** — 운영 DB에 접근하지 않았다. `project_tasks`의 인덱스는 `idx_project_tasks_project (project_id, id)` 하나뿐이고 담당·기한 인덱스가 없다. 조회는 워크스페이스의 프로젝트 범위로 좁힌 뒤 거르므로 인덱스는 더하지 않고, 6단계에서 dev DB로 `EXPLAIN`을 남긴다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 확인했다. 바뀌는 시그니처는 `ToolApprovalRepository.claimForResolution`(호출자 `ToolApprovalResolutionHandler.validateAndClaim` 하나, decision은 `ResolveToolApprovalService`가 갖고 있음)과 `ProjectTaskRevision.byMember`(호출자 `CreateProjectTaskService`·`UpdateProjectTaskService`). `AgentChatTurnCreationHandler.create`는 `SendAgentChatMessageService` 하나가 부른다. 새 컨트롤러가 생길 때마다 `AbstractWebTest`의 `@MockkBean(types=[…])`에 의존을 더해야 한다(이미 대부분의 서비스와 `AssigneeHandler`가 있다). 새 예외는 `BaseExceptionMappingTest`, 새 노출 enum은 `ExposedEnumContractTest`, 새 설정은 `ApplicationYamlTest`가 본다. `HandlerInterceptor`·`WebMvcConfigurer`는 지금 없다 |
| 되돌리기 | 복구 비용은 얼마인가 | 마이그레이션은 새 표 둘(실행 기록, 메일)과 nullable 칸 셋(`agent_chat_messages.note_states`, `agent_chat_approvals.decision`, `project_task_revisions.change_source`)만 더한다. 기존 값을 덮지 않으므로 코드 revert로 돌아간다. 되돌릴 수 없는 것은 나간 메일뿐이다(spec 「실패와 되돌리기」) |
| 사람에게 물은 것 | spec의 열린 질문에 답이 났나 | ① 도구 이름 짝 표: **server가 이름을 정하고 APP-929가 따른다**(사용자 결정). 작업 enum의 `toolName`이 정본이다. ② 상한 값: 50건·30회(사용자 결정). ③ R1 성능: 위 실측 줄. ④ 제품 정의 문장: `product/` 담당 확인이 남아 있지만 구현 순서에는 영향이 없다. finalize 때 PRD와 함께 고친다 |

spec과 다른 구현 선택 하나: spec은 쓰기 가드를 "애너테이션 + 인터셉터 한 곳"이라 적었다. `HandlerInterceptor`는 컨트롤러가 돌려준 본문을 실행 기록에 저장하거나 저장된 응답을 그대로 돌려줄 수 없어, 같은 "한 곳"을 `@Around` aspect로 구현한다(`spring-boot-starter-aspectj`는 이미 의존에 있다). 설계 결정은 같고 구현 수단만 다르므로 착수 뒤 이슈 댓글 ③으로 남긴다.

## 건드리는 것

`K` = `src/main/kotlin/com/heymoa`, `T` = `src/test/kotlin/com/heymoa`, `M` = `src/main/resources/db/migration`.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `M/V…__agent_chat_note_states.sql` | (신규) | `agent_chat_messages.note_states jsonb NULL` |
| `K/agentchat/domain/AgentChatMessage.kt` | USER 행에 `scope`만 | `noteStates` 칸. `createUser`가 받는다 |
| `K/agentchat/domain/NoteState.kt` | (신규) | `noteId` · `meetingStatus` · `analysisFlowStatus` 값 객체 |
| `K/agentchat/application/AgentChatTurnCreationHandler.kt` | 턴과 USER 행 생성 | 범위 노트의 상태를 찍어 USER 행에 넣는다(`ReadMeetingAnalysisFlowHandler`, `NoteRepository`) |
| `K/agentchat/application/DispatchAgentChatHandler.kt` | `start`·`resume`이 요청 DTO 조립 | USER 행의 `noteStates`·`createdAt`을 싣는다. 설정이 꺼져 있으면 싣지 않는다 |
| `K/agentchat/infra/ai/dto/AgentChatMessageApiRequest.kt` · `ResumeApprovalApiRequest.kt` | 지금 필드 | `noteStates?` · `requestedAt?`(null이면 직렬화하지 않음) |
| `K/agentchat/infra/AgentChatProperties` 또는 기존 agent-chat Properties | — | 두 필드 전송 설정(기본 꺼짐). 기존 agent-chat Properties가 있으면 거기에 더한다 |
| `M/V…__agent_chat_approval_decision.sql` | (신규) | `agent_chat_approvals.decision varchar(20) NULL` |
| `K/agentchat/domain/ToolApproval.kt` | `status`, `resolve` | `decision` 칸. 가드가 읽는 `approvedForWrite`(RESOLVING+APPROVED decision 또는 APPROVED) |
| `K/agentchat/application/ToolApprovalRepository.kt` · `K/agentchat/infra/persistence/ToolApprovalJpaRepository.kt` | `claimForResolution(id)` — status만 바꾸는 조건부 UPDATE | `claimForResolution(id, decision)` — 같은 UPDATE에서 decision도 쓴다 |
| `K/agentchat/application/ToolApprovalResolutionHandler.kt` · `ResolveToolApprovalService.kt` | decision은 서비스만 안다 | `validateAndClaim`이 decision을 받아 claim에 넘긴다 |
| `M/V…__agent_chat_approval_executions.sql` | (신규) | 실행 기록 표, PK `(approval_id, item_key)` |
| `K/agentchat/domain/AgentApprovalExecution.kt` · `K/agentchat/application/AgentApprovalExecutionRepository.kt` · `K/agentchat/infra/persistence/…` | (신규) | 실행 기록 엔티티와 저장소 |
| `K/agentchat/presentation/api/AgentApi.kt` · `ApprovedAgentWrite.kt` · `AgentRead.kt` | (신규) | 클래스 표식 `@AgentApi`, 메서드 표식 `@ApprovedAgentWrite(operation)` · `@AgentRead` |
| `K/agentchat/domain/AgentWriteOperation.kt` | (신규) | 작업 enum. 각 값이 ai 도구 이름(`toolName`)을 가진다 — 짝 표의 정본 |
| `K/agentchat/presentation/api/AgentApiAspect.kt` | (신규) | `@Around`: 읽기는 턴·소유자·멤버 검사, 쓰기는 spec 1절의 여섯 단계. 실행 기록 저장·재생 |
| `K/agentchat/application/AgentApiAccessHandler.kt` | (신규) | aspect가 부르는 검사. `AgentChatTurnRepository.findLiveByChatId`, `WorkspaceAccessHandler.requireMember` 재사용 |
| `K/agentchat/application/exception/AgentApprovalInvalidException.kt` · `K/common/presentation/api/response/AppErrorType.kt` · `GlobalExceptionHandler.kt` | — | 새 오류 코드 하나와 매핑 |
| `M/V…__task_revision_change_source.sql` · `K/project/domain/ProjectTaskRevision.kt` | `byMember`·`byApproval` | `change_source`(`MEMBER`·`AGENT_CHAT`, NULL은 MEMBER로 읽음). `byAgent` 팩토리 |
| `K/project/application/CreateProjectTaskService.kt` · `UpdateProjectTaskService.kt` · command DTO | `byMember` 고정 | command의 변경 경로로 `byMember`/`byAgent`를 고른다. 공개 경로는 `MEMBER` 기본값 |
| `K/agentcontext/application/GetInternalNoteContextService.kt` · `InternalNoteContextResult` · `InternalNoteContextResponse.TranscriptLineResponse` | `speaker`만 | `speakerAssigned` |
| `K/project/application/ProjectTaskQueryDao.kt` · `K/project/infra/persistence/ProjectTaskQueryDaoImpl.kt` | 필터 없는 `workspaceTasks` | 필터 조회(담당·기한·상태·프로젝트) 추가. 기존 메서드는 그대로 |
| `K/project/application/GetAgentTasksService.kt` | (신규) | R1. 멤버 검사 후 필터 조회 |
| `K/analysis/application/GetNoteTidyStatusService.kt` | (신규) | R2. 검토 스냅샷과 화자 분리 상태로 이름 없는 화자 수, 담당·기한 빈 검토 항목, 남은 항목 수 |
| `K/project/application/PatchProjectTaskHandler.kt` · `K/analysis/application/PatchMeetingReviewItemHandler.kt` · `K/note/application/PatchNoteHandler.kt` · `PatchNoteAgendaHandler.kt` | (신규) | 바꾼 필드만 덮어쓰기. 잠금 안에서 최신 값을 읽고 필드를 얹어 기존 서비스의 로직으로 저장, `before`와 비교해 `overwritten` 계산 |
| `K/project/application/BatchProjectTasksService.kt` · `K/analysis/application/BatchMeetingReviewItemsService.kt` | (신규) | W1·W2(항목별), W3(전부 아니면 전무) |
| 도메인별 `presentation/api/Internal*AgentController.kt` (project · workspace · note · analysis · proposal · diarization · notification) | (신규) | `@AgentApi` 컨트롤러. 공개 Response DTO 재사용, `target`·`overwritten` 포장 |
| `K/agentchat/presentation/api/dto/AgentWriteResponse.kt` | (신규) | `data` · `target{kind,id}` · `overwritten` 포장, 일괄 항목별 결과 |
| `K/workspace/application/SendInvitationEmailHandler.kt` · `K/workspace/infra/email/*` | 초대 전용 발송기 | `K/common/application/email/`의 메일 종류를 받는 발송 인터페이스로 일반화. 초대는 그 구현의 한 종류 |
| `M/V…__note_result_mails.sql` · `K/note/domain/NoteResultMail.kt` · `NoteResultMailRecipient.kt` | (신규) | 메일과 수신자별 `sent_at` |
| `K/note/application/SendNoteResultMailService.kt` · `NoteResultMailConsumer.kt` · `K/note/domain/NoteOutboxEvent.kt` | (신규 · 값 추가) | 202 접수, outbox `NOTE_RESULT_MAIL_REQUESTED`, 소비자 claim-check |
| `K/note/infra/NoteResultMailProperties.kt` | (신규) | 하루 한도 30 · 창 1일 |
| `K/agentchat/infra/AgentApiMetrics.kt` · 메일 지표 | (신규) | 내부 쓰기 결과(작업·성공·거절 코드), 메일 종류별 발송 성공·실패 |
| `src/main/resources/application.yml` | — | 새 Properties 기본값 |
| `T/support/docs/AbstractWebTest.kt` | 공유 목 목록 | 새 서비스·핸들러 추가 |
| `T/agentchat/presentation/api/AgentApiCoverageTest.kt` | (신규) | `@AgentApi` 클래스의 GET이 아닌 매핑은 전부 `@ApprovedAgentWrite`, GET은 `@AgentRead`인지 검사 |

배치 결정: 가드·실행 기록·작업 enum은 승인 행을 소유하는 `agentchat`에 둔다. 내부 컨트롤러는 각 도메인의 `presentation/api/`에 두되 이름을 `Internal*AgentController`로 맞춰 기존 분석용 내부 컨트롤러와 구분한다. 메일 발송 인터페이스는 초대와 회의 결과 메일이 같이 쓰므로 `common`으로 올린다.

## 순서

### 1. 턴 노트 상태와 턴 시각

- 바꾸는 것: `note_states` 마이그레이션, `NoteState`, `AgentChatMessage`, `AgentChatTurnCreationHandler`, `DispatchAgentChatHandler`, 두 요청 DTO, 전송 설정(기본 꺼짐)
- 검증: `./gradlew test --tests '*AgentChat*' --tests '*DispatchAgentChat*' --tests 'ApplicationYamlTest'` — 설정을 켠 IT에서 `MockServers.ai`로 받은 시작·재개 요청 본문에 같은 `noteStates`·`requestedAt`이 있고, 승인 대기 중 분석 흐름 상태를 바꿔도 재개 값이 같다. 설정을 끄면 두 필드가 본문에 없다
- 되돌리기: 이 커밋 revert. 칸은 nullable이라 남아도 된다

### 2. 승인 decision 저장

- 바꾸는 것: `decision` 마이그레이션, `ToolApproval.decision`, `claimForResolution(id, decision)`, `validateAndClaim`·`ResolveToolApprovalService`
- 검증: `./gradlew test --tests '*ToolApproval*' --tests '*ResolveToolApproval*'` — claim 뒤 행이 `RESOLVING`이고 decision이 저장된다. 더블 클릭 claim이 여전히 한 번만 성공한다
- 되돌리기: revert

### 3. 쓰기·읽기 가드와 실행 기록

- 바꾸는 것: 실행 기록 마이그레이션·엔티티·저장소, `@AgentApi`·`@ApprovedAgentWrite`·`@AgentRead`, `AgentWriteOperation`, `AgentApiAspect`, `AgentApiAccessHandler`, 새 오류 코드, `AgentApiCoverageTest`. 실행 기록 저장은 서비스 호출과 한 트랜잭션에서 하고(먼저 행을 넣어 동시 요청을 PK로 거른다), 업무 오류 응답은 별도 트랜잭션으로 남긴다
- 검증: `./gradlew test --tests '*AgentApi*' --tests 'BaseExceptionMappingTest' --tests 'ExposedEnumContractTest'` — 테스트 전용 `@AgentApi` 컨트롤러로 여섯 거절(승인 없음·거절된 승인·다른 소유자·끝난 턴·짝 불일치·멤버 아님)과 재생(같은 approvalId 두 번 → 서비스 한 번)을 본다. 애너테이션 없는 쓰기 매핑을 넣으면 커버리지 테스트가 실패한다
- 되돌리기: revert. 아직 이 가드를 쓰는 경로가 없다

### 4. 할 일 이력의 변경 경로

- 바꾸는 것: `change_source` 마이그레이션, `ProjectTaskRevision.byAgent`, 두 할 일 서비스의 command
- 검증: `./gradlew test --tests '*ProjectTask*'` — 공개 경로의 이력은 `MEMBER`, 변경 경로를 `AGENT_CHAT`으로 준 command는 `AGENT_CHAT`
- 되돌리기: revert

### 5. 내부 읽기 경로

- 바꾸는 것: 할 일 목록·이력, 멤버(`email` 제외 응답), 게스트, 노트 상세, 안건, 검토·검토 요약, 분석 흐름, 제안·제안 이력, 프로젝트 목록·상세의 `Internal*AgentController`와 DocsTest, `speakerAssigned`
- 검증: `./gradlew test --tests '*AgentController*' --tests '*InternalAgentContext*'` 와 `./gradlew clean openapi3` — DocsTest 스니펫이 생성되고, ApiTest가 끝난 턴·다른 소유자를 거절한다. 멤버 응답에 `email`이 없다
- 되돌리기: revert

### 6. 일괄 읽기 R1·R2

- 바꾸는 것: `ProjectTaskQueryDao` 필터 조회, `GetAgentTasksService`, `GetNoteTidyStatusService`, 두 경로
- 검증: `./gradlew test --tests '*ProjectTaskQueryDao*' --tests '*NoteTidyStatus*'` — 필터 조합별 결과. dev DB에서 필터 조회의 `EXPLAIN`을 PR 본문에 남긴다
- 되돌리기: revert

### 7. 쓰기 경로와 바꾼 필드만 덮어쓰기

- 바꾸는 것: 네 Patch Handler, 노트 생성·수정, 안건 생성·수정·삭제, 참석자·게스트 참석자, 검토 항목 생성·수정, 할 일 생성·수정, 화자 셋, 알림 읽음의 `Internal*AgentController`와 DocsTest. 변경 경로는 `AGENT_CHAT`
- 검증: `./gradlew test --tests '*AgentController*' --tests '*Patch*Handler*'` — 승인 뒤 사람이 다른 필드를 고쳐도 남고, 같은 필드는 덮이며 `overwritten`에 실린다. 확정된 검토·끝나지 않은 회의는 공개 경로와 같은 코드로 거절된다. 같은 approvalId로 두 번 보내면 노트·할 일이 하나만 생긴다
- 되돌리기: revert

### 8. 일괄 쓰기 W1~W5

- 바꾸는 것: `BatchProjectTasksService`(W1·W2), `BatchMeetingReviewItemsService`(W3), 화자 전체·참석자 거울(W4·W5), 상한 Properties(50)
- 검증: `./gradlew test --tests '*Batch*'` — W1에서 한 항목이 권한으로 실패해도 나머지가 반영되고 항목별 결과·실행 기록이 남는다. W3에서 한 항목이 실패하면 아무것도 안 바뀐다. 51건은 400
- 되돌리기: revert

### 9. 회의 결과 메일

- 바꾸는 것: 발송 인터페이스 일반화(초대 동작 그대로), 메일·수신자 표, `SendNoteResultMailService`, outbox 이벤트, `NoteResultMailConsumer`, 한도 Properties(30/일), 경로(202)
- 검증: `./gradlew test --tests '*InvitationEmail*' --tests '*NoteResultMail*'` — 초대 메일 테스트가 그대로 통과한다. 멤버 아닌 userId가 섞이면 전부 거절, 회의 전체 발송은 명단이 다르면 거절, 같은 메시지를 두 번 소비해도 `sent_at`이 있는 수신자에게는 다시 안 나간다, 31번째는 429
- 되돌리기: revert. 실제 발송은 `invitation.email.enabled`와 같은 방식의 설정이 켜진 환경에서만 일어난다

### 10. 지표

- 바꾸는 것: `AgentApiMetrics`(aspect에서 작업·결과별로 셈), 메일 종류별 발송 성공·실패
- 검증: `./gradlew test --tests '*Metrics*'`
- 되돌리기: revert

## 마지막 관문

10단계 뒤 APP 워크트리에서 `./gradlew spotlessCheck build`를 한 번 통째로 돌린다. CI는 `CI_TESTS=true`일 때만 테스트를 돌므로 이 로컬 실행이 사실상 유일한 테스트 관문이다.

그다음 PR 전에 계약 미러를 docs `main`에 먼저 넣는다.

- `./gradlew clean openapi3`로 만든 `build/api-spec/openapi3.yml`을 `contracts/specs/openapi3-server.yml`에 미러(절차는 skill `pr-flow`)
- `contracts/agent-chat-flow.md` §3 문장과 시퀀스
- `openapi3-ai.yml`의 두 필드는 APP-928이 넣는다. 들어갔는지 확인만 한다

PR 본문에 그 docs 커밋 SHA를 적는다. APP → PRO 병합은 `/moa:finalize APP-927`이 한다.

배포 때는 server를 먼저 내고, ai가 `noteStates`·`requestedAt`을 받는 버전으로 배포된 것을 확인한 뒤 1단계의 전송 설정을 켠다.

## 안 하는 것

- ai 쓰기 도구·provider·ai 쓰기 스위치 — APP-929. 도구 이름은 `AgentWriteOperation`이 정본이므로 이 커밋이 들어가면 APP-929에 이름 목록을 알린다
- 기존 내부 읽기 경로의 `turnId` 필수화
- `project_tasks` 담당·기한 인덱스 — 6단계 `EXPLAIN`에서 필요가 보이면 별도 이슈
- 이력 경로 값의 화면 표시, 검토 항목 이력 표
- 사용자·워크스페이스 시간대 설정
- PRD·`product/` 문장 수정 — finalize
