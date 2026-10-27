# MCP 읽기 도구 확장 — 묶기 Handler 부터 도구 다섯과 할 일 조건까지 아홉 커밋

- 이슈: [APP-1460](https://linear.app/minswon/issue/APP-1460) — 부모 [APP-1368](https://linear.app/minswon/issue/APP-1368)
- spec: docs `origin/main:projects/PRO-68-에이전트-검색과-할-일-데스크톱-CLI/spec/APP-1460/spec.md` @ `a8601f3`
- 코드 기준: heymoa-server `origin/dev` @ `df0b1f67`
- 프로젝트 브랜치: 없음. 레지스트리는 `MOA_PROJECT_BRANCHES=true` 이지만 이 레포의 `AGENTS.md` 가 `dev` 에서 `feature/app-{N}-{설명}` 을 따 PR 로 병합한다고 정하고, `origin` 에 `pro-68/*` 브랜치도 없다. 레포 규칙을 따른다
- APP 브랜치: `feature/app-1460-mcp-read-tools` ← `dev`
- 병합: PR 을 `dev` 에 squash. 커밋이 여럿이라 `gh pr merge --squash --subject "[APP-1460] MCP 읽기 도구 확장 (#N)"`
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. `contracts/server-agent.md`(docs `a8601f3`)를 봤다. 도구 추가는 §2 표에 줄이 늘 뿐이고, 깨지는 것은 `list_project_items` 의 `kind=AGENDA` 하나다(spec 이 수용). §3 의 신뢰 등급 예시 `AI_GENERATED` 는 아직 내보낸 적 없는 값이라 `AI_PROPOSAL` 로 고쳐도 기존 클라이언트가 깨지지 않는다. §4 의 `list_open_tasks` 커서(마지막 할 일 ID)는 조건 없는 경로에서 그대로다. REST 계약(`openapi3`)은 MCP 를 담지 않아 `clean openapi3` 결과가 바뀌지 않는다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 의 실측(결정 0개·할 일 6건·`AGENDA` 0개)은 10/27 운영 MCP 호출이다. 「회의록 전용 항목이 있다」는 spec 이 짐작이라고 적었고 이 plan 은 그 숫자에 기대지 않는다. 회의 간 연결 범위 30 은 `AnalysisProperties.meetingLinkNotes` 기본값으로 확인했다. `list_meeting_links` 소요 시간은 재지 않았다(아래 「사람에게 물은 것」) |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 마이그레이션 없음(새 조회는 기존 `transcript_segments.sequence` 열). 호출자: `GetNoteService` 는 `NoteController`·`InternalNoteAgentController`, `GetMeetingReviewSummaryService` 는 `MeetingReviewController`·`InternalAnalysisAgentController` 가 부르고 둘 다 `AbstractWebTest` 목이다 — Handler 로 내려도 두 서비스의 시그니처는 그대로라 호출부·목·DocsTest 가 안 바뀐다. `GetAgentTasksService` 는 `InternalProjectAgentController` 가 부른다. 새 인자는 기본값(null)이라 호출이 그대로지만 반환형이 `WorkspaceTaskPage` 로 바뀌어 네 곳을 고친다 — 컨트롤러 한 줄(`.tasks`), `InternalProjectAgentControllerDocsTest` 의 목 반환값, `GetAgentTasksServiceIT`·`GetAgentTaskPageServiceIT` 의 결과 읽기. `TranscriptSegmentRepository` 는 인터페이스라 새 메서드를 쓰는 단위 시험 목만 영향(지금 없음). 빈 이름: `GetAgentMeetingLinksService`(agentcontext)와 겹치지 않게 `GetAgentProjectMeetingLinksService` 로 둔다. 새 Handler·서비스 이름 다섯은 `origin/dev` 에 없음을 확인했다 |
| 되돌리기 | 복구 비용은 얼마인가 | 데이터를 쓰지 않는다. 각 커밋을 revert 하면 원상복구된다. 배포 뒤 문제가 나면 server 배포 하나를 되돌린다. 못 되돌리는 지점이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | ① 옛 모양 요약의 문장 위치 — 코드로 답이 났다. `MeetingReviewSummaryFactory` 의 세 경로(안건 확정 `settled`·옛 안건 `agenda`·옛 클러스터 `legacy`) 모두 `description` 을 채우고, `legacy` 는 `sentences` 를 그대로 `description` 에 복사한다. 그래서 `description`·`conclusions`·`openItems` 만 내면 빠지는 문장이 없다. ② `list_meeting_links` 소요 시간 — 설계를 바꾸는 질문이 아니라 배포 뒤 사용 내역 ms 로 본다. 막히면 `meetingLinkNotes` 를 줄인다(spec 「어떻게 실패하나」) |

## 무엇을 건드리나

모든 경로는 `<모듈>/src/main/kotlin/com/heymoa/` 아래다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| core `agentdelegation/application/AgentMeetingScopeHandler.kt` | (신규) | 위임 워크스페이스 묶기. `requireNote(userId, workspaceId, meetingId): Note` 와 `requireProject(userId, workspaceId, projectId)`. 기존 두 서비스의 세 줄을 옮긴 것 |
| core `agentdelegation/application/GetAgentMeetingTranscriptService.kt` | 묶기 세 줄을 직접 갖고 있다 | Handler 를 부른다 |
| core `agentdelegation/application/ResolveAgentScreenService.kt` | `meetingIn`·`NEW_MEETING` 분기가 같은 판정을 갖고 있다 | Handler 를 부른다 |
| core `note/application/NoteDetailHandler.kt` | (신규) | `GetNoteService` 본문(시작자·시각·참석자·자동 종료를 모아 `NoteResult.from`)을 옮긴 것. 접근 확인은 하지 않는다 — 부르는 쪽이 한다 |
| core `note/application/GetNoteService.kt` | 조립을 직접 한다 | `requireNoteWithProject` 뒤 Handler 를 부른다 |
| core `analysis/application/MeetingReviewSummaryHandler.kt` | (신규) | `GetMeetingReviewSummaryService` 본문(최신 SUMMARY 요청 → 영역 → 관계 원장/옛 관계 → 팩토리)을 옮긴 것. 접근 확인 없음 |
| core `analysis/application/GetMeetingReviewSummaryService.kt` | 조립을 직접 한다 | `requireNoteMember` 뒤 Handler 를 부른다 |
| core `agentdelegation/application/AgentMeetingReviewReader.kt` | (신규) | 검토 상태 판정(`NONE`·`PENDING`·`APPROVED`)과 「승인된 검토본의 `included=true` 항목」, 명제 ID → 검토 항목 ID 대응을 한곳에. 상세·항목·요약·안건 네 서비스가 같이 쓴다. `@Component`(Handler 와 같은 층) |
| core `agentdelegation/application/GetAgentMeetingService.kt` | (신규) | `get_meeting` |
| core `agentdelegation/application/GetAgentMeetingRecordService.kt` | (신규) | `get_meeting_record`. 검토본·담당 풀이(`AssigneeHandler.resolveOnNote`)·근거 발화(`findAllByNoteIdAndIdIn`) |
| core `agentdelegation/application/GetAgentMeetingSummaryService.kt` | (신규) | `get_meeting_summary`. Handler 결과에서 승인 전이면 `itemIds` 를 비우고, 승인 뒤에는 `included=true` 항목만 남긴다 |
| core `agentdelegation/application/GetAgentMeetingAgendasService.kt` | (신규) | `list_meeting_agendas`. `NoteAgendasHandler.read` 의 명제 ID 를 검토 항목 ID 로 바꾼다 |
| core `agentdelegation/application/GetAgentProjectMeetingLinksService.kt` | (신규) | `list_meeting_links`. `ProjectMeetingLinksHandler.read` 뒤 출발 회의별 순번 → 발화 |
| core `agentdelegation/application/dto/AgentMeetingDtos.kt` | 회의 목록·전사 DTO | 상세·항목·요약·안건·연결 결과 DTO 와 검토 상태 열거형을 더한다 |
| core `transcription/application/TranscriptSegmentRepository.kt` | 순번으로 찾는 함수가 없다 | `findAllByNoteIdAndSequenceIn(noteId, sequences)` |
| persistence `transcription/infra/persistence/TranscriptSegmentJpaRepository.kt` · `TranscriptSegmentRepositoryImpl.kt` | `findAllByNoteIdAndIdIn` 이 있다 | 같은 모양의 파생 쿼리 하나. 빈 목록이면 쿼리 없이 빈 결과(기존 함수와 같다) |
| core `project/application/GetAgentTasksService.kt` | `workspaceTaskPage(…, null, null)` 전건 | `invoke` 에 `limit: Int? = null`, `after: WorkspaceTaskCursor? = null` 을 더해 넘기고 `WorkspaceTaskPage` 를 돌려준다. 기존 호출부는 `.tasks` 를 읽도록 한 줄 고친다(`InternalProjectAgentController`). 시험 셋도 같이(위 「경계」) |
| api `agentdelegation/presentation/mcp/MeetingTools.kt` | `list_meetings`·`get_meeting_transcript` | `get_meeting`·`get_meeting_record`·`get_meeting_summary`·`list_meeting_agendas`. 항목 커서(「검토판:itemId」) 코덱 |
| api `agentdelegation/presentation/mcp/ProjectKnowledgeTools.kt` | `KIND` 가 `ProposalKind` 전체, `list_open_tasks` 는 `GetOpenTasksService` 만 | `KIND` 에서 `AGENDA` 를 빼고 공개(`MeetingTools` 가 같이 쓴다). `list_meeting_links` 추가. `list_open_tasks` 에 조건 입력과 두 번째 경로, 「기한:할 일 ID」 커서 코덱. 서버 지침의 `REVIEWED` 상수 옆에 `AI_PROPOSAL` |
| api `agentdelegation/presentation/mcp/McpServerConfig.kt` | 지침이 `REVIEWED` 만 말한다 | 회의 도구 쓰는 순서와 두 신뢰 등급 |
| persistence testFixtures `support/fixture/Fixtures.kt` | `approvedNodes` 가 모든 항목을 `projectSelected = true` 로 만든다 | `projectSelected` 를 항목별로 받는 인자(기본은 지금처럼 전부 `true`). 회의록 전용 결정과 검토 중(승인 없는) 검토본을 만들 수 있게 한다 |
| 루트 test `agentdelegation/presentation/mcp/MeetingToolsIT.kt` | 회의 목록·전사 | 새 회의 도구 넷의 시험 |
| 루트 test `agentdelegation/presentation/mcp/ProjectKnowledgeToolsApiTest.kt` | 프로젝트 기억 도구 | `list_meeting_links`·`list_open_tasks` 조건·`AGENDA` 거절 |
| 루트 test `project/application/GetAgentTasksServiceIT.kt` | 전건 조건 조회 | 쪽 나눔과 커서 |
| 루트 test `transcription/infra/persistence/TranscriptSegmentRepositoryIT.kt` | (신규, 없으면) | 순번 조회가 다른 노트의 발화를 집지 않는다 |

**배치를 여기서 정한 것**

- 검토 상태·항목 대응은 `agentdelegation` 의 `AgentMeetingReviewReader` 에 둔다. 화면에는 같은 판정이 없고(화면은 검토본을 통째로 준다), MCP 만 쓰는 규칙(승인 전 `itemIds` 를 비움)이라 `analysis` 로 내리지 않는다. 여럿이 쓰게 되면 그때 내린다
- 명제 ID → 검토 항목 ID 대응은 `MeetingReviewSummaryFactory.Items.byProposal` 과 같은 규칙(`originalProposalRef.proposalId`)이다. 팩토리의 private 클래스를 꺼내지 않고 `AgentMeetingReviewReader` 에 같은 한 줄을 둔다. 팩토리를 건드리면 화면 요약 시험 범위가 넓어진다
- `KIND` 는 `ProjectKnowledgeTools` 컴패니언에 두고 `MeetingTools` 가 import 한다. 같은 api 모듈·같은 패키지라 경계 규칙에 안 걸린다

## 순서

### 1. 위임 워크스페이스 묶기 Handler

- 바꾸는 것: `AgentMeetingScopeHandler` 신규, `GetAgentMeetingTranscriptService`·`ResolveAgentScreenService` 가 그것을 부르게
- 검증: `./gradlew :core:build` · `./gradlew test --tests 'com.heymoa.agentdelegation.*'`(기존 `MeetingToolsIT`·`McpToolsIT` 의 「다른 워크스페이스 회의 → 찾을 수 없습니다」가 그대로 통과)
- 되돌리기: 이 커밋만 revert

### 2. 노트 상세·회의 요약 조립을 Handler 로

- 바꾸는 것: `NoteDetailHandler`·`MeetingReviewSummaryHandler` 신규, 두 서비스가 접근 확인 뒤 Handler 를 부르게. 동작은 그대로
- 검증: `./gradlew :core:build` · `./gradlew :api:test` · `./gradlew test --tests '*NoteControllerApiTest' --tests '*InternalNoteAgentControllerApiTest' --tests '*MeetingReviewIT' --tests '*UpdateNoteContextServiceIT' --tests '*PausedMeetingFollowupFlowIT'`
- 되돌리기: 이 커밋만 revert. 화면 응답이 바뀌지 않았음을 기존 DocsTest·ApiTest 가 지킨다

### 3. 검토 상태 판정과 `get_meeting`

- 바꾸는 것: `AgentMeetingReviewReader`(이 단계에서는 상태 판정만), `GetAgentMeetingService`, DTO, `MeetingTools.getMeetingTool`
- 검증: `MeetingToolsIT` 에 더한다 — 상세 필드, 참석자에 이메일 없음, 주제가 있으면 `notice`, 검토본 없음 `NONE`·승인 없는 검토본 `PENDING`·승인 `APPROVED`, 다른 워크스페이스 노트 → 찾을 수 없습니다. `./gradlew test --tests '*MeetingToolsIT'`
- 되돌리기: 이 커밋만 revert(도구 하나가 사라진다)

### 4. `get_meeting_record`

- 바꾸는 것: `AgentMeetingReviewReader` 에 「승인된 포함 항목」, `GetAgentMeetingRecordService`, 항목 커서, `Fixtures.approvedNodes` 의 `projectSelected` 인자
- 검증: `MeetingToolsIT` — 승인된 검토에 반영 결정 1·회의록 전용 결정 1을 두면 `inProject` 가 갈리고 회의록 전용 쪽은 `list_project_items` 에 안 나온다. `included=false` 항목은 안 나온다. 검토 중이면 `items` 가 빈다. 반영된 할 일의 `projectItemId` 가 `taskId` 다. `evidence.atMs` 로 `get_meeting_transcript(fromMs)` 를 부르면 그 발화가 나온다. 커서로 두 쪽을 이어 읽는다. 다른 워크스페이스 → 찾을 수 없습니다. `./gradlew test --tests '*MeetingToolsIT' --tests '*ProjectKnowledgeTools*'`
- 되돌리기: 이 커밋만 revert. 픽스처 인자는 기본값이 지금과 같아 다른 시험에 영향이 없다

### 5. `get_meeting_summary`

- 바꾸는 것: `GetAgentMeetingSummaryService`, `MeetingTools.getMeetingSummaryTool`, `AI_PROPOSAL` 상수
- 검증: `MeetingToolsIT` — 요약 요청이 없으면 `NOT_AVAILABLE`, 실패면 `FAILED`, 성공·검토 중이면 `trust=AI_PROPOSAL` 이고 문장 `itemIds` 가 비어 있다, 승인 뒤에는 `itemIds` 가 `get_meeting_record` 의 `itemId` 와 같다(회의록에서 뺀 항목은 빠진다). 요약 콜백은 `Fixtures.meetingAnalysis` 의 summary 인자로 만든다
- 되돌리기: 이 커밋만 revert

### 6. `list_meeting_agendas`

- 바꾸는 것: `AgentMeetingReviewReader` 의 명제 → 항목 대응, `GetAgentMeetingAgendasService`, `MeetingTools.listMeetingAgendasTool`
- 검증: `MeetingToolsIT` — 회의 중 안건이 `AI_PROPOSAL` 로 나온다, 승인 전 문장 `itemIds` 가 비고 승인 뒤 채워진다, 명제 ID 가 응답에 없다. 안건 행은 `AgendaRepository.replaceAll` 로 만든다(필요하면 `Fixtures` 에 조각 하나 — 인자를 받는 조각만)
- 되돌리기: 이 커밋만 revert

### 7. 순번 조회와 `list_meeting_links`

- 바꾸는 것: `TranscriptSegmentRepository.findAllByNoteIdAndSequenceIn` 과 구현, `GetAgentProjectMeetingLinksService`, `ProjectKnowledgeTools.listMeetingLinksTool`
- 검증: `TranscriptSegmentRepositoryIT` — 같은 순번이 다른 노트에 있어도 그 노트 것만 나온다. `ProjectKnowledgeToolsApiTest` — 연결의 `trust=AI_PROPOSAL`, 근거 발화가 **출발 회의**의 것, `scope.recentEndedMeetings` 가 설정값, `meetingId` 로 좁히면 그 회의에 닿는 연결만, 그 프로젝트가 아닌 `meetingId`·다른 워크스페이스 프로젝트 → 찾을 수 없습니다. 연결 콜백은 `Fixtures.meetingAnalysis` 의 relations 인자로 만든다. `./gradlew :persistence:build` · `./gradlew test --tests '*TranscriptSegmentRepositoryIT' --tests '*ProjectKnowledgeToolsApiTest'`
- 되돌리기: 이 커밋만 revert

### 8. `list_open_tasks` 조건

- 바꾸는 것: `GetAgentTasksService` 의 `limit`·`after` 인자와 반환형, `InternalProjectAgentController` 한 줄과 그 DocsTest 목, `GetAgentTaskPageServiceIT` 의 결과 읽기, `listOpenTasksTool` 의 입력·두 번째 경로·커서
- 검증: `GetAgentTasksServiceIT` — 쪽 크기 2로 세 건을 두 쪽에 나눠 빠짐·겹침 없이 읽는다. `ProjectKnowledgeToolsApiTest` — `assignee=me, status=COMPLETED` 가 내 끝난 할 일만 화면 순서로 준다, 조건 없는 호출은 지금과 같은 결과·커서, 다른 워크스페이스 할 일 ID 커서는 거절. `./gradlew :api:test --tests '*InternalProjectAgentController*'` · `./gradlew test --tests '*GetAgentTasksServiceIT' --tests '*GetAgentTaskPageServiceIT' --tests '*ProjectKnowledgeToolsApiTest'`
- 되돌리기: 이 커밋만 revert. 앱 안 챗봇 경로는 기본값으로 지금과 같다

### 9. `AGENDA` 제거, 서버 지침, 도구 설명

- 바꾸는 것: `KIND` 에서 `AGENDA` 제거(`list_project_items`·`get_meeting_record` 공통), `McpServerConfig` 지침, 도구 설명의 `inProject=false`·`AI_PROPOSAL` 안내
- 검증: `ProjectKnowledgeToolsApiTest` — `list_project_items(kind=AGENDA)` 가 「입력이 도구 형식과 다릅니다」. `McpToolsIT` 의 `tools/list` 단언(지금은 `get_connection` 포함만 본다)에 새 도구 다섯의 이름이 모두 있고 모두 `readOnlyHint` 인지를 더한다. `./gradlew test --tests 'com.heymoa.agentdelegation.*'`
- 되돌리기: 이 커밋만 revert

## 마지막 관문

9단계 뒤, PR 을 열기 전에 `./gradlew spotlessCheck build` 를 한 번 통째로 돌린다. CI 는 `CI_TESTS=true` 일 때만 테스트를 돌아 평소엔 `bootJar` 만 하므로(APP-718) **로컬 실행이 유일한 테스트 관문**이다.

같은 흐름에서 할 것:

- 계약 미러: docs `contracts/server-agent.md` §2(도구 다섯과 `list_open_tasks` 입력, `list_project_items` 선택지) · §3(`AI_PROPOSAL`, `review.state`) · §4(항목 커서, 조건 경로 커서)를 skill `pr-flow` 의 미러 절차로 고친다. 코드가 원본이고 문서는 요약이다
- REST 계약은 바뀌지 않는다. `./gradlew clean openapi3` 결과가 `dev` 와 같은지만 본다
- PR 의 Impact 에 배포 뒤 볼 것: 사용 내역의 새 도구 이름별 호출 수·실패·소요 ms(특히 `list_meeting_links`), `list_project_items` 실패 증가 여부

## 안 하는 것

- 검색(APP-1463)·회의록 색인(APP-1459·APP-1462)·할 일 쓰기(APP-1461) — spec 「범위 밖」
- heymoa-web 연결 화면의 `TOOL_LABEL` 표 — 새 도구는 영어 원문으로 보이고 깨지지 않는다. 이슈는 아직 없다
- `MeetingReviewSummaryFactory` 의 명제 대응을 공용으로 꺼내기 — 이번에는 같은 규칙 한 줄을 따로 둔다
- 회의 간 연결 쪽 나눔·끝점의 명제 → 항목 변환 — spec 「무엇을 포기했나」

---

<!--
규약
- 날짜를 쓰지 않는다. 순서는 이슈 번호가, 시점은 git 과 Linear 가 안다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-nnn-<slug>/plan.md 에 저장한다.
- 보조 문서는 같은 이슈 폴더의 docs/ 아래에만 저장한다.
-->
