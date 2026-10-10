# 에이전트 내부 경로 모듈 구조 재구현 — 순서

- 이슈: [APP-1049](https://linear.app/minswon/issue/APP-1049)
- spec: docs `docs/app-1049/agent-internal-modules:projects/PRO-56-인앱-에이전트-도구와-컨텍스트/spec/APP-1049/spec.md` @ `3a16f13`
- 프로젝트 브랜치: `pro-56/인앱-에이전트-도구와-컨텍스트` ← `dev` (`e3029f2`로 다시 만듦, 옛 것은 `archive/pro-56-legacy`)
- APP 브랜치: `feat/app-1049/agent-internal-modules` ← `pro-56/인앱-에이전트-도구와-컨텍스트`
- 병합: APP → PRO는 `merge-worktree.sh`로 squash(`[APP-1049] …`), PRO → `dev`는 PR rebase. 둘 다 아래 마지막 관문과 docs 미러 뒤
- 검증: `./gradlew spotlessCheck build`
- 참조본(동작의 정본, 코드는 복사하지 않는다): `archive/pro-56-legacy`(APP-927) · `feat/app-938/agent-card-scope @ b7f654b`(APP-938). 옛 기능 diff는 `git diff 84860654 b7f654b`
- 보조 문서: [`docs/porting-map.md`](docs/porting-map.md) — 옛 파일 171개마다 새 자리, `dev` 시그니처 변화, 위험(H1–H13). `dev` 기준 `e3029f2`에서 조사

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 내부 경로·operation은 DocsTest 식별자를 그대로 두면 같다(porting-map H13). 어긋나는 것은 둘이고 spec이 받아들였다: 손님 목록 응답의 페이지 필드(`WorkspaceGuestListResponse`가 `dev`에서 `totalCount·hasMore·next*`를 갖게 됨, APP-1032), 할 일 검색 `assignee=me`의 회의 라벨 포함(`WorkspaceTaskFilter`, APP-1043). ai 세션(heymoa-5f)에 두 차이를 알렸고 받아들였다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 충돌 약 90건·파일 수는 `git merge-tree --write-tree origin/dev feat/app-938/agent-card-scope`와 `git diff --name-status -M`으로 쟀다. 테스트 수(2978·3003)는 옛 게이트 로그 값이고 이번 기준이 아니다 — 이번 기준은 "옛 시나리오마다 대응 테스트" |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | porting-map §2가 옛 파일 전부를, §3이 기능이 부르는 `dev` 클래스 전부를 대조했다. 테스트 더블: `AbstractWebTest`의 `@MockkBean(types=…)` 하나(H11), `RecordingInvitationEmailSender`(H8), `Fixtures`는 `dev` 것에 합친다(H12). 마이그레이션 7개는 옛 이름 그대로 `persistence`로(H4, spec 결정) |
| 되돌리기 | 복구 비용은 얼마인가 | `dev`에서 커밋 하나 revert. 마이그레이션은 열·표·인덱스 추가뿐이라 남아도 무해. 내부 경로는 ai가 안 부르면 안 쓰이고 턴 노트 상태는 설정이 꺼져 있다 |
| 사람에게 물은 것 | spec의 열린 질문에 답이 났나 | 열린 질문 없음. 브랜치 처리(PRO 재생성·docs specs 복구)는 사용자가 정했고, 마이그레이션 이름·할 일 필터·메일 어댑터 자리·손님 응답은 spec에 결정으로 적었다 |

## 건드리는 것

파일 단위 표는 [`docs/porting-map.md`](docs/porting-map.md) §2가 정본이다. 여기에는 배치가 갈릴 수 있는 것만 정한다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `api/.../agentchat/presentation/api/Internal*AgentController.kt` (8개) | (신규) 옛 구현은 각 도메인 `presentation`에 있었다 | 전부 이 패키지. 경로는 그대로 |
| `api/.../agentchat/presentation/api/dto/AgentProjectTasksRequests.kt` · `AgentPatchMeetingReviewItemsRequest.kt` | (신규) | `AgentBatchItems`를 import하므로 agentchat dto |
| 나머지 에이전트 전용 DTO | (신규) | 소유 도메인 `presentation/api/dto` |
| `api/.../agentchat/presentation/api/{AgentApi*,AgentApiAspect,AgentWriteRunner,AgentWriteResponse,AgentBatchItems}.kt` | (신규) | 가드. `api/build.gradle.kts`에 aspectj 의존 직접 선언 |
| `core/.../agentchat/application/{AgentScopeHandler,AgentApiAccessHandler,AgentApprovalExecutionHandler,AgentApiMetrics}.kt` · `AgentScopeTarget`·`AgentWriteOperation` | (신규) | core 유스케이스 |
| `core/.../shared/infra/{AgentBatchWriteProperties,AgentChatTurnContextProperties,NoteResultMailRateLimitProperties,MailMetrics}.kt` | (신규) | application이 읽음 |
| `core/.../shared/application/FieldPatch.kt` · `shared/application/email/*` | (신규) | `common`에 새 파일 금지 |
| `api/.../shared/infra/email/{SesEmailSender,LoggingEmailSender,EmailProperties}.kt` | `api/.../workspace/infra/email/*Invitation*` | 일반 발송기로 이름을 바꾸고 초대 본문은 workspace에 남긴다 |
| `api/.../common/presentation/api/GlobalExceptionHandler.kt` | APP-1047 문구·분기 | `errorTypeOf` 추출 + 예외 셋. `BaseExceptionMappingTest` 앵커 갱신 |
| `persistence/src/main/resources/db/migration/V20261006_*`·`V20261009_1636__*` | (신규, 옛 이름) | 버전 그대로 |
| `persistence/src/testFixtures/.../Fixtures.kt` | `dev` 픽스처 | 옛 헬퍼(`toolApproval`·`liveTurn(card)`·`foreignTask` 등)를 합친다 |

## 순서

각 단계는 커밋 하나 이상이고, 단계 끝에서 그 단계 명령이 녹색이어야 다음으로 간다. 단계마다 구현 → 단계 리뷰(spec 준수·코드 품질·rule `modules`·`architecture`·`testing` 준수) → 지적 반영 순으로 돈다.

### 1. 공용 기반·설정·마이그레이션

- 바꾸는 것: `FieldPatch`, Properties 셋, `application.yml` 키, 마이그레이션 7개(옛 이름), `api/build.gradle.kts` aspectj
- 검증: `./gradlew :core:build :persistence:build :api:build` · `./gradlew test --tests '*ApplicationYamlTest' --tests '*Migration*'`
- 되돌리기: 이 커밋 revert. 동작 변화 없음

### 2. 턴 노트 상태와 승인 결정

- 바꾸는 것: `NoteState`, `AgentChatMessage`(+Entity) `noteStates`, `AgentChatTurnCreationHandler`, `ToolApproval`(+Entity) `decision`, `claimForResolution(id, decision)`(Repository·Jpa·Impl), `ToolApprovalResolutionHandler`, `ResolveToolApprovalService`, `ClaimedApproval`, `DispatchAgentChatHandler`(`AgentChatAiPort`), `application/dto`의 ai 요청 DTO
- 검증: `./gradlew :core:test :persistence:build` · `./gradlew test --tests '*ToolApprovalResolution*' --tests '*DispatchAgentChat*' --tests '*AgentChatTurnContext*'`
- 되돌리기: revert. 설정 기본 끔이라 켜기 전에는 요청 모양이 같다

### 3. 도메인 Handler 추출(명시적 저장)

- 바꾸는 것: `dev` 서비스에서 다시 뽑는다 — `PatchNoteHandler`·`PatchNoteAgendaHandler`(+`UpdateNote(Agenda)Service`), `Add`/`PatchMeetingReviewItemHandler`·`BatchPatchMeetingReviewItemsService`·`AssigneeHandler.shown`·`GetNoteTidyStatusService`·`MeetingReviewResponseAssembler`, `ProjectTaskChangeSource`·revision `changeSource`·`PatchProjectTaskHandler`·`Update/CreateProjectTaskService`·커맨드, `GetAgentTasksService`(`WorkspaceTaskFilter`로 판정, 옛 필터에만 있던 조건은 그 필터에 더함), 노트 컨텍스트 `speakerAssigned`
- 검증: `./gradlew :core:test` · `./gradlew test --tests '*PatchProjectTaskHandler*' --tests '*UpdateProjectTaskService*' --tests '*GetAgentTasksService*' --tests '*ProjectTaskQueryDao*' --tests '*NoteTidyStatus*' --tests '*InternalNoteContext*' --tests '*MeetingReview*' --tests '*ProjectTask*'` · `./gradlew :api:test --tests '*MeetingReview*DocsTest' --tests '*ProjectTask*DocsTest' --tests '*AgentContext*DocsTest'`
- 되돌리기: revert. 화면 동작 회귀는 기존 MeetingReview·ProjectTask 테스트가 잡는다

### 4. 메일 일반화와 회의 결과 메일

- 바꾸는 것: `shared.application.email` 계약, `MailMetrics`, `api` `shared.infra.email` 발송기·`EmailProperties`, 초대 메일 소비자·본문 전환(`save` 유지), `RecordingInvitationEmailSender`; `NoteResultMail`·`Recipient` 모델+Entity+Repository, `SendNoteResultMailService`, 디스패처, 소비자(`api` `note/application/NoteResultMailConsumer.kt`, dev 의 `InvitationEmailConsumer` 선례), 본문·템플릿, `NoteOutboxEvent` 값, 제한 예외
- 검증: `./gradlew :core:test :api:build` · `./gradlew test --tests '*InvitationEmail*' --tests '*NoteResultMail*' --tests '*NoteResultEmailContent*'`
- 되돌리기: revert. 초대 메일 로그 logger 이름이 바뀐다 — PR Impact

### 5. 가드 핵심(승인·범위·실행 기록)

- 바꾸는 것: core — `AgentScopeTarget`·`AgentWriteOperation`·`AgentWriteTargetKind`, `ScopeQueryDao.findProjectIdsOfNotes`(+Impl), `AgentScopeHandler`, `AgentApiAccessHandler`, `ToolApproval.requestHash`·`bindRequest`, `AgentApprovalExecution` 모델·Entity·Repository·Handler, 예외 둘, `AgentApiMetrics`. api — `GlobalExceptionHandler.errorTypeOf`·`AppErrorType`, 애너테이션·`AgentApiAspect`·`AgentWriteRunner`·`AgentWriteResponse`·`AgentBatchItems`
- 검증: `./gradlew :core:test :api:test` · `./gradlew test --tests '*AgentApiAspect*' --tests '*AgentApiCoverage*' --tests '*BaseExceptionMapping*' --tests '*ScopeRefResolver*' --tests '*BoundaryRule*' --tests '*ModuleBoundaryRule*'`
- 되돌리기: revert. 아직 이 가드를 쓰는 경로가 없다

### 6. 내부 읽기 경로

- 바꾸는 것: `GET` 내부 경로 전부(노트·안건·검토·요약·흐름·정리 현황·제안·프로젝트·할 일·검색·리비전·멤버·손님)를 `api` `agentchat.presentation.api`에, DTO, `AbstractWebTest` 목, `AgentReadDocumentation`, `DocsFixtures`, 읽기 DocsTest·ApiTest
- 검증: `./gradlew :api:test` · `./gradlew test --tests '*Internal*AgentController*' --tests '*AgentApiCoverage*' --tests '*BoundaryRule*'`
- 되돌리기: revert. 경로가 사라질 뿐 다른 동작 변화 없음

### 7. 내부 쓰기·일괄 쓰기·결과 메일 경로

- 바꾸는 것: 노트·안건·참여자 쓰기, 검토 항목 생성·수정·일괄, 할 일 생성·수정·일괄 둘, 화자, 알림 읽음, 결과 메일. `AgentWriteDocumentation`, `ExposedEnumContractTest` 고정, 쓰기 DocsTest·ApiTest, `Fixtures` 헬퍼. 쓰기 경로마다 저장 뒤 다시 읽는 통합 테스트(spec "잡지 못할 수 있는 것")
- 검증: `./gradlew :api:test` · `./gradlew test --tests '*Internal*AgentController*' --tests '*AgentApi*' --tests '*ExposedEnumContract*'`
- 되돌리기: revert

### 8. 계약 생성과 대조

- 바꾸는 것: 코드 변경 없음이 목표. `./gradlew clean openapi3` 결과를 docs `main`의 `openapi3-server.yml`과 대조해 내부 경로 수·operation·오류 코드가 같고 차이가 손님 응답 페이지 필드와 `dev` 쪽뿐인지 본다. 어긋나면 DocsTest 식별자를 고친다
- 검증: `./gradlew clean openapi3` · 대조 스크립트(경로 블록 diff)
- 되돌리기: 해당 없음

## 마지막 관문

7단계와 8단계 뒤, 브랜치 전체 리뷰의 지적을 반영한 다음 한 번 통째로 돈다.

```
./gradlew spotlessCheck build
./gradlew :core:build :persistence:build :infra:build :api:build :realtime:build
./gradlew clean openapi3
```

`spotlessCheck build`는 PR CI도 돌지만 그물일 뿐이다(skill `pr-flow`). 이 관문을 통과한 뒤 docs 미러를 올리고, 그다음 APP → PRO squash, PRO → `dev` PR 순이다. PR 병합은 사용자 확인 뒤다.

## 안 하는 것

- APP-935·936·937(턴 확인·pull 노트 상태), ai 레포(APP-928·929·1050)
- 옛 브랜치 삭제 — PRO → `dev` 병합을 원격에서 확인한 뒤 마감에서
- APP-938 spec 마감(TASK 대상·성립 못 하는 기준·(나) 규칙 정정)은 이 이슈 마감과 함께 `docs/pro-56/specs`에 넣는다
