# 범위·ai 검색 포트 → 검색 서비스 → MCP search 도구, 세 커밋

- 이슈: [APP-1463](https://linear.app/minswon/issue/APP-1463) — 부모 [APP-1368](https://linear.app/minswon/issue/APP-1368)
- spec: docs `origin/main:projects/PRO-68-에이전트-검색과-할-일-데스크톱-CLI/spec/APP-1463/spec.md` (#309)
- 코드 기준: heymoa-server `pro-68/에이전트-검색과-할-일-데스크톱-CLI` @ `18ef8f9d`
- APP 브랜치: `feature/app-1463-mcp-search` ← `pro-68/에이전트-검색과-할-일-데스크톱-CLI`
- 병합: APP → `pro-68` squash, `pro-68` → `dev` rebase merge
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | MCP 도구 하나가 는다. REST·AsyncAPI 는 그대로라 `openapi3` 경로 수가 같아야 한다. ai 경로는 APP-1367·1462 계약 그대로 부른다(`{query, noteIds|projectIds, limit}` → `{items:[{rank, …}]}`). ai `pro-68` @ `95671296` 의 `search_router.py`·`schemas/search.py` 로 필드 이름을 확인했다 |
| 실측 | 근거 숫자 | spec 에 숫자가 없다. 워크스페이스 노트 수가 클 때의 비용은 재지 않았다 — 아래 「이 plan 이 정한 것」 Q4 |
| 경계 | 호출자·테스트 더블 | `GetAgentMeetingRecordService` 의 항목 조립을 Handler 로 내리면 그 서비스의 결과가 같아야 한다(`MeetingToolsApiTest` 계열). MCP 렌더링 함수를 공유로 옮기면 `get_meeting_record`·`list_project_items` 출력이 같아야 한다. 새 포트의 구현은 api 하나라 `AbstractWebTest` 목에 더할 것이 없다(DocsTest 대상 아님). `MockServers.ai` 가 이미 `analysis.ai.base-url` 이다 |
| 되돌리기 | 복구 비용 | 읽기 전용 도구 하나와 조회 하나다. revert 로 원상복구 |
| 사람에게 물은 것 | spec 의 열린 질문 | 없다(G1·G2 사용자 결정) |

## 이 plan 이 정한 것

| # | 정한 것 | 버린 것 |
|---|---|---|
| Q1 | ai 호출은 포트 `AgentSearchPort`(core `agentdelegation/application`) 하나에 대상별 메서드 다섯, 구현 `AgentSearchAiClient`(api `agentdelegation/infra/ai`). 결과는 `AgentSearchHits<T>`(`Found(items)` · `Unavailable`)로 돌려주고 예외로 흐름을 가르지 않는다. 못 쓴 이유는 클라이언트가 로그로 남기고 값에 싣지 않는다 — 부르는 쪽이 할 일이 같다 | 예외로 가르기: 다섯을 병렬로 부르고 하나씩 모으는 자리에서 try 가 다섯 겹이 된다 |
| Q2 | 병렬은 `Executors.newVirtualThreadPerTaskExecutor()` (선례 `MergedAudioAssembler`). 각 호출의 상한은 HTTP 읽기 시간이고 `AgentSearchProperties`(`agent-search.connect-timeout`·`read-timeout`)로 받는다. 읽는 것이 클라이언트뿐이라 api `agentdelegation/infra/ai` 에 둔다(rule `modules`: application 이 안 읽으면 쓰는 모듈) | 별도 합류 대기 한도: 읽기 시간이 이미 상한이라 두 값이 어긋날 자리만 생긴다 |
| Q3 | 차단기는 두지 않는다. 실패는 대상별 `UNAVAILABLE` 로 끝나고 채팅 차단기와 섞이지 않는다 | 검색 전용 차단기: ai 가 멈추면 읽기 시간만큼 기다리는 비용이지만, 채팅처럼 연속 호출이 쌓이는 경로가 아니다. 잦으면 그때 더한다 |
| Q4 | 범위 조회는 `AgentMeetingQueryDao` 에 `findNoteScope(workspaceId, projectId?)`(노트 ID·프로젝트 ID 쌍) 하나를 더한다. 프로젝트는 `ProjectQueryDao.findAllByWorkspaceId`. 노트 수 상한은 두지 않는다 — 노트 ID 13자 × 수천도 수십 KB 라 ai 의 `IN` 필터로 충분하다고 보고, 운영에서 외부 호출 경계 로그의 소요 ms 로 본다 | 상한·나눔: 재지 않은 문제에 규칙을 먼저 만든다 |
| Q5 | 회의록 항목 조립(담당 풀기·근거 `atMs`·`projectItemId`)을 `AgentMeetingRecordHandler` 로 내려 `get_meeting_record` 와 검색이 같이 쓴다 | 사본: 「같은 질문에 같은 답」이 갈라진다 |
| Q6 | MCP 렌더링 중 두 도구가 같이 쓰는 것(지식 항목·회의록 항목·회의 제목 표·발화 안내 문구)을 `McpRendering`(internal object)으로 옮긴다 | 검색 도구에 다시 쓰기: 출력 모양이 두 벌이 된다 |
| Q7 | 다시 읽기는 한 읽기 트랜잭션(`TransactionTemplate` readOnly)에서 대상마다 걸린 노트·프로젝트별로 한다. ai 호출은 트랜잭션 밖이다 | 서비스 전체 `@Transactional`: ai 를 기다리는 동안 커넥션을 쥔다 |

## 무엇을 건드리나

| 파일 | 무엇으로 바뀌나 |
|---|---|
| core `agentdelegation/application/AgentSearchPort.kt` | (신규) 포트와 결과 타입 `AgentSearchHits`·대상별 적중 DTO |
| api `agentdelegation/infra/ai/AgentSearchProperties.kt` · `application.yml` · `application-test.yml` | (신규) 연결·읽기 시간. 시험은 읽기 시간 1초 |
| core `agentdelegation/application/AgentMeetingQueryDao.kt` · persistence `AgentMeetingQueryDaoImpl` | `findNoteScope` |
| core `agentdelegation/application/AgentMeetingRecordHandler.kt` | (신규) 회의록 항목 조립. `GetAgentMeetingRecordService` 가 부른다 |
| core `agentdelegation/application/SearchAgentKnowledgeService.kt` · `dto/AgentSearchDtos.kt` | (신규) 범위 → 병렬 검색 → 다시 읽기 |
| api `agentdelegation/infra/ai/AgentSearchAiClient.kt` | (신규) HTTP/1.1, `X-Internal-Token`, 상태별 결과, 외부 호출 경계 로그 |
| api `agentdelegation/presentation/mcp/McpRendering.kt` · `MeetingTools` · `ProjectKnowledgeTools` | 공유 렌더링으로 옮김(출력 동일) |
| api `agentdelegation/presentation/mcp/SearchTools.kt` | (신규) `search` 도구 |
| api `McpServerConfig` | 지침에 검색 |

```mermaid
flowchart LR
    A[1 범위 조회·포트·클라이언트] --> B[2 검색 서비스·다시 읽기]
    B --> C[3 MCP search·지침]
```

## 순서

### 1. 범위 조회와 ai 검색 포트·클라이언트
- 검증: `AgentSearchAiClientIT`(`MockServers.ai`) — 다섯 경로·본문·`X-Internal-Token` 을 `takeRequest` 로, 200 → `Found` 순위순, 424·5xx·401·400·읽기 시간 초과 → `Unavailable`. `AgentMeetingQueryDaoImplIT` — 워크스페이스·프로젝트 범위, 다른 워크스페이스 노트 없음
### 2. 검색 서비스와 다시 읽기
- 검증: `SearchAgentKnowledgeServiceIT` — 범위 밖 `meetingIds`·`projectId` 거절, 뒤집힌 명제·사라진 안건·지운 노트 거름, 명제 `recordItemId`, 회의록 항목 `inProject=false`, 전사 `segmentId`. `GetAgentMeetingRecordService` 기존 시험 그대로
### 3. MCP `search` 도구와 지침
- 검증: `SearchToolsApiTest` — 대상별 묶음, 일부 424 면 그 묶음만 `UNAVAILABLE`, 모두 실패면 거절, 범위 밖 흔적 없음, 회수 뒤 401. 기존 `MeetingTools`·`ProjectKnowledgeTools` API 시험 그대로

## 실패 경로

| 실패 | 어디서 | 시험 |
|---|---|---|
| ai 424·5xx·시간 초과·연결 실패 | 클라이언트 → `Unavailable`, WARN | 클라이언트 IT |
| ai 401·400 | 클라이언트 → `Unavailable`, ERROR | 클라이언트 IT |
| 모든 대상 실패 | 도구가 거절 | API 시험 |
| 범위 밖 ID | `AgentMeetingScopeHandler` 예외 → 「찾을 수 없습니다」 | 서비스 IT·API 시험 |
| 다시 읽기에서 사라짐 | 결과에서 뺌 | 서비스 IT |

## 마지막 관문

`./gradlew spotlessCheck build` 를 통째로, 그 뒤 `./gradlew clean openapi3` 경로 수가 그대로인지 본다.

## 안 하는 것

- 기존 ai 경로(채팅·제목)의 `X-Internal-Token`, 검색 차단기, 노트 수 상한
- docs 계약 미러 — `pro-68` → `dev` 직전
