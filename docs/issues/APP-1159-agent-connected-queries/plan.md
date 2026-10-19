# 에이전트 조건·연결·근거 조회 구현 순서

- 이슈: [APP-1159](https://linear.app/minswon/issue/APP-1159)
- spec: docs `docs/app-1159/agent-connected-queries:projects/PRO-56-인앱-에이전트-도구와-컨텍스트/spec/APP-1159/spec.md` @ `6bb718f`
- 프로젝트 브랜치: 없음. 레지스트리는 프로젝트 브랜치를 권하지만 현재 server AGENTS.md의 `dev` 기반 작업 지침을 우선한다.
- APP 브랜치: `feature/app-1159-agent-connected-queries` ← `dev @ 68f7a877`; 병합 준비 사본은 `feature/app-1159-merge-ready` (`dev @ 78db7326`)
- 병합: 로컬 검증과 변경 리뷰 후 APP → dev squash PR. 병합은 구현 검증 뒤 별도 마감 절차로 수행한다.
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 기존 `ProjectKnowledgeController`와 `InternalProjectAgentController`의 입력·응답은 유지한다. 새 채팅 조회는 `/internal/v2/.../query/...`에만 두고 Controller에 `@AgentRead`를 적용하고 request/response DTO에서 계약을 생성한다. 공용 docs의 owner/source 표는 server 생성물을 정본으로 둔다. |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 이슈의 초기 후보 수는 기본 정책이며 성능 실측이 아니다. 제한 전 원본 조건과 입력 순위 정렬을 적용하고 SQL 반환량·검사량·호출 수·응답량을 따로 측정한다. 기존 API 검사 자료를 재사용하고 대규모 합성 자료를 추가한다. |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 확인했나 | 기존 조회와 AI의 `knowledge_graph.py` 깊이 1 어댑터를 읽었다. 새 API 채택은 APP-1160이다. 새 Controller 의존 목은 `AbstractWebTest` 한 곳에 등록한다. 원본 테이블과 기존 가드·페이지 위치를 재사용하며 조회용 새 저장소·원장·기록은 만들지 않는다. |
| 되돌리기 | 복구 비용은 얼마인가 | 추가 API는 순수 읽기다. AI의 새 계약 사용을 중단하면 기존 호출로 돌아간다. 페이지 조회가 서버 상태를 소비하지 않는다. 새 버전·지문·스냅샷·락·강제 격리 수준은 추가하지 않는다. |
| 사람에게 물은 것 | spec 열린 질문에 답이 났나 | 사용자 최신 지시와 chatbot %8 정정안에 따라 추가 일관성 계층을 제거했다. 후보 묶음/전체 검색과 경로/대상 필터는 구분한다. 전사 끝 순번은 범위만 고정하며 본문·화자 전체의 과거 상태를 보장하지 않는다. |

## 건드리는 것

| 파일·영역 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `core/.../agentcontext/application/` | 기존 내부 컨텍스트·전사 조회 | 추가 유스케이스를 원본별로 둔다. 기존 Result·Projection·도메인 값을 재사용하며 모든 원본을 평탄화하는 범용 노드 모델·DAO는 만들지 않는다. |
| `core/.../shared/infra/AgentQueryProperties.kt` · `src/main/resources/application.yml` | 설정 없음 | 기본값과 최대 반환·후보·관계·근거·전사 페이지 한도 설정. 기존 관계 확장 예산은 재사용한다. |
| `core/.../project/application/ExpandProjectKnowledgeRelationsService.kt` | 승인 지식 BFS | 기존 동작을 유지하면서 새 경로에서 재사용할 순차 확장·방문 관리 부분을 Handler로 분리할 필요를 검토한다. 서비스 간 직접 호출은 추가하지 않는다. |
| 기존 원본별 `QueryDao`와 `persistence` 구현 | 각 도메인의 Querydsl 조회 | 메서드에 ID 집합·카드 범위·필터·기존 커서·한도를 추가한다. `JPAQueryFactory`와 기존 Q 타입을 사용하고 새 투영은 `@QueryProjection` Row → core Projection으로 옮긴다. SQL 리소스·JDBC 의존은 추가하지 않는다. |
| `api/.../agentcontext/presentation/api/InternalAgentQueryController.kt` · `dto/` | 신규 | 직접/후보 항목, 조건 검색, 관계 확장, 전체 전사 페이지 계약을 구분한다. 공통 응답과 기존 턴 가드를 사용한다. |
| 예외·전역 매핑·`AppErrorType` | 기존 요청·범위·승인 충돌 오류 | 기존 예외를 우선 재사용하며, 실제로 새 구분이 필요한 경우에만 매핑을 추가한다. |
| `api/src/test/.../InternalAgentQueryControllerDocsTest.kt` · `AbstractWebTest` | 신규 계약 없음 | 성공·검증·핵심 오류 스니펫과 서비스 목 등록 |
| `core/src/test/.../agentcontext/` | 신규 로직 없음 | 페이지 재시도·후보 순서·순차 확장·경로 보존 검사 |
| `src/test/.../agentcontext/` | 기존 컨텍스트 시험 | 실제 DB·HTTP로 기존 가드·후보 정렬·페이지·기존 승인 버전·전사 경계·근거/사람 참조 검사 |
| 공용 docs REST 미러 | 기존 계약 | `clean openapi3` 생성물의 신규 내부 계약 반영. 내부 전용 변경은 public client에 영향을 주지 않는지 확인한다. |

## v1·v2 조회 계약과 모듈 내부 처리

현재 사용하는 v1 경로와 구조상 유효한 v1 조회는 유지한다. 현재 정본 안건을 다루지 못하는 옛 사전 안건 CRUD는 제거한다. 이 이슈의 새 채팅 조회는 `/internal/v2/.../query/...`로만 발행한다. v1의 `/query/` 별칭이나 자동 리다이렉트는 두지 않는다. 기존 AI는 v1을 사용하며 APP-1160이 v2의 DTO와 이어 읽기를 구현한 뒤 전환한다. URL의 API 버전과 기존 원본의 approvalVersion·revision은 별개의 값이다.

같은 유스케이스의 조회라도 입력·범위·결과가 같지 않으므로 서비스를 단순히 합치지 않는다.

| 유스케이스 | 기존 v1 조회 | v2 조회의 차이 | 모듈 안에서 공유하는 처리 |
|---|---|---|---|
| 할 일 | 에이전트 조건 검색은 전건 반환. 기존 웹 목록은 기한·ID 페이지 | 카드 범위를 DB 조건에 포함한 페이지, 별도 AI 순위 후보 | core의 `AgentTaskQueryHandler`가 조건 계산, persistence의 `ProjectTaskQueryDao`가 조건·정렬·한도를 처리한다. 후보만 CASE 순위를 사용한다. |
| 안건 | 현재 정본 GET은 ordinal 순 목록과 문장·소속 정보. 옛 content·createdBy 기반 채팅 CRUD는 제거 | ID 순 헤더 페이지, 알려진 ID 직접 조회, 명제 소속 조건 | core 서비스는 반환 목적을 나누고 persistence의 `AgendaQueryDao`가 헤더와 소속 조건을 처리한다. 상세 전체 적재로 헤더를 만들지 않는다. |
| 원본 명제 | viewer 조회는 노트 전체 최신 명제·구조, 별도 판 이력 | 조건·ID/판 페이지, 순위 후보, 알려진 판과 독립 인용·안건 페이지 | viewer의 전체 조립은 유지하고, `ProposalQueryDao` 안에서 최신 판 조건·인용 투영을 공유한다. viewer를 호출한 뒤 메모리에서 잘라내지 않는다. |
| 원본 명제 관계 | relation-events는 분석·색인용 사건 증분 피드 | 현재/이력 관계의 순차 확장과 목표·continuation | `RelationEventQueryDao`가 열림·닫힘 의미를 적용한다. 사건 피드와 관계 탐색은 응답 단위가 달라 별도 메서드를 유지한다. 원본 명제 BFS는 판 키·사건 순번을 사용하므로 승인 지식의 ID·관계 커서 BFS와 별도로 둔다. |
| 승인 지식 목록·후보 | 목록은 승인 판·ID 페이지와 근거를 제공 | 카드 노트 범위, 근거 없는 요약 페이지, AI ID·판 순위 후보 | `ProjectKnowledgeQueryDao`의 노드·할 일 조회와 병합을 공유한다. 후보의 순위와 일반 목록의 ID 순서는 각각 유지한다. |
| 승인 지식 상세·근거 | 상세가 항목과 관계·근거를 제공 | 지정한 할 일 과거 판, 카드 범위, 관계·근거·승인 출처의 독립 페이지 | `ReadAgentKnowledgeHandler`가 v2의 프로젝트·승인 판·항목 읽기를 공유한다. v2 DAO가 페이지와 단건 커서 소속 확인의 조건을 공유한다. v1 상세의 전체 근거 ID 조회는 기존 경로로 유지한다. |
| 승인 Graph | AI는 v1에 한 홉씩 요청. v1 DTO는 `truncatedAtHop` 포함 | 루트·목표 조건·종료 사유·도달 깊이·모든 continuation | `ProjectKnowledgeTraversalHandler`의 순차 BFS를 양쪽 서비스가 사용한다. v1은 기존 기본 옵션과 DTO, v2는 카드·예산·목표 옵션과 DTO를 사용한다. |
| 회의 목록·연결 | 컨텍스트용 목록, 최근 N개 회의 묶음에서 해당 회의에 닿는 양방향 연결 | 프로젝트별 종료 회의 헤더 페이지, 출발 회의 callback의 outgoing 연결 | `EndedMeetingQueryDao`가 제한 조회하고 기존 Reader의 파싱과 `ProjectMeetingLinkAssembly.connections`의 조립을 공유한다. callback 선택·region 조건은 기존 묶음 조회와 제한 조회에 각각 남는다. v2의 빈 outgoing으로 incoming 부재를 판단하지 않는다. |
| 전사 | 분석용 증분 조회와 종료 경계 | 최초 끝 순번 고정, 페이지 위치·완료 여부·화자 참조 | `InternalTranscriptSyncQueryDao`의 투영과 조회를 공유한다. v1의 throughSequence 기본값은 null이고 v2 서비스가 상한을 전달한다. |

| 모듈 | 처리 책임 | 버전 분리 방식 |
|---|---|---|
| `api` | 요청 바인딩, 기존 토큰·턴·카드 가드, Response 변환과 REST Docs | 기존 Controller는 v1, `InternalAgentQueryController`는 v2 매핑만 소유한다. 도메인 로직을 Controller에 복사하지 않는다. |
| `core` | 원본별 Service의 유스케이스 조율, 공유 Handler, Query·Result·Projection과 DAO 포트 | v1/v2 패키지나 서비스를 복제하지 않는다. 기존 가드 경계가 다른 서비스는 유지하고, 조건 계산은 `AgentTaskQueryHandler`, v2 안의 승인 판 검사는 `ReadAgentKnowledgeHandler`, v1·v2 승인 Graph의 BFS는 `ProjectKnowledgeTraversalHandler`에서 공유한다. 원본 명제 BFS와 v1의 멤버 확인·승인 판 검사는 각각 유지한다. |
| `persistence` | 원본별 Querydsl WHERE·ORDER BY·LIMIT, Row→Projection | 버전별 DAO를 만들지 않는다. v1은 기존 인자·기본값으로 호출하고 v2는 카드·페이지·후보 조건을 명시한다. |
| 루트 조립 | 실제 DB·HTTP 검증과 설정 조립 | 같은 자료로 v1 응답과 v2 응답이 각각의 계약을 유지하는지 확인한다. `infra`·`realtime`과 모듈 의존 방향은 바꾸지 않는다. |

승인 Graph의 프로젝트·승인 판 검사도 목록·후보·상세와 같은 `ReadAgentKnowledgeHandler.project`를 사용한다. v1의 워크스페이스 멤버 검사는 기존 `ReadProjectKnowledgeHandler`에 남긴다. 서로 다른 인증 경계를 합치거나 재검증 계층을 추가하지 않는다.

### 레거시 소비 확인과 제거 범위

| 묶음 | 확인한 소비·구조 | 처리 |
|---|---|---|
| v1 승인 지식·Graph·회의 연결·전사·색인 피드·정본 안건 | AI의 `project_knowledge.py`, `knowledge_graph.py`, `reads.py`, `context_source.py`, `live_client.py`, `relation_ledger.py`, `agendas.py`에서 호출을 확인했다. MCP는 기존 서비스를 직접 사용한다. | 경로·소비 DTO를 유지한다. v2는 APP-1160에서 명시적으로 채택한다. |
| 옛 채팅 사전 안건 GET(turnId), POST, 단건 PUT·DELETE | 정본 `Agenda`는 title·completed·proposalIds를 사용한다. 옛 `NoteAgendaRepository`는 createdBy가 있는 행만 조회하므로 현재 정본 안건을 누락한다. AI·web 소스에서 옛 CRUD 소비를 찾지 못했고 코드에도 server ②까지만 유지할 호환 경로로 표시돼 있었다. | 경로와 전용 DTO·서비스·포트·도메인·구매핑을 제거한다. 길이 상수 1,000은 `Agenda`로 옮긴다. 기존 DB 행·createdBy·ordinal과 과거 승인 식별 값은 보존한다. |
| v1 내부 전건 할 일·명제·명제 판 이력 | 현재 소비 코드에서 호출을 찾지 못했지만 현재 원본으로 동작한다. 공개 대응 경로는 web이 사용한다. | 검색 0건만으로 제거하지 않는다. v1 계약군으로 유지한다. |

옛 turnId 안건 GET이 분석용 정본 GET으로 넘어가지 않도록 기존 `!turnId` 조건은 유지한다. 분석의 정본 GET/PUT와 web 공개 GET은 그대로 사용한다. 배포된 AI가 옛 안건 도구를 제거한 버전인지와 외부 호출 이력은 이번 소스 점검으로 확정하지 않는다.

승인 지식 목록의 afterItemId, 직접 상세의 afterRelationId·afterEvidenceId는 v1과 같이 approvalVersion이 있어야 이어 읽는다. 판 없이 재개하면 400, 판이 바뀌면 기존 409다. 새 그래프 continuation과 afterSourceItemId에는 소속 검증·새 버전 체계를 확대하지 않는다.

화자 조회는 발화 지정→라벨 지정 우선순위를 사용하지만 표면별 노출은 다르다. 기존 외부 위임 전사는 화자 분리 확정 전 라벨을 숨기며, v2 내부 전사는 미지정 라벨을 원본대로 제공한다. 이를 같은 응답 규칙으로 합치지 않는다. v1은 기존 트랜잭션 설정을 유지하고 v2에는 readOnly 외의 격리 강제를 추가하지 않는다.

## 순서

### 0. 잘못 추가한 구현 제거와 원본별 호출 경계

- 미커밋 `AgentQueryDaoImpl`, `agent-query/*.sql`, JDBC 의존과 이에 묶인 범용 Node·Handler·Service를 제거한다. 사용자 최신 지시를 반영한 spec과 기존 도메인 코드는 보존한다.
- 추가 서비스는 `operator fun invoke` 하나만 가진다. 공유 조율만 Handler로 추출하며 Service → Service 호출과 기존 가드의 중복 구현을 두지 않는다.
- `InternalAgentQueryController`에서 기존 `@AgentApi`·`@AgentRead`를 사용한다. 프로젝트 목록 조회는 `visibleProjects`, 노트 원문은 `cardsOf`에서 프로젝트 카드와 명시 노트 카드를 구분해 DAO 조건으로 전달한다. API 가드를 서비스 안에 다시 만들지 않는다.
- 검증: JDBC 의존·SQL 리소스·범용 Node 참조가 남지 않았는지 변경 파일을 확인하고, 아래 원본별 통합 검사로 대체 동작을 확인한다.

### 원본별 구현과 확인할 동작

| 원본 | 기존 구현과 구체적인 변경 | 검증할 경계 |
|---|---|---|
| 할 일 조건 검색 | `GetAgentTasksService`의 조건 계산을 `AgentTaskQueryHandler`로 옮겨 기존 전건 경로와 새 페이지 서비스가 함께 사용한다. `WorkspaceTaskFilter`에 허용 프로젝트 집합과 후보 ID를 추가하고 기존 `workspaceTaskPage`의 WHERE에서 적용한다. 업무 정렬은 기존 `(due, taskId)` 커서다. | 카드 밖 자료가 페이지를 차지하지 않음, `me`에 기존 화자 지정 해석 포함, null 기한·같은 기한 경계, 설정 최대값, 재시도 |
| AI 할 일 후보 | 같은 필터에 후보 ID 집합을 걸어 원본 판정을 한다. 전달받은 순서의 제한된 후보 구간을 검사하고 반환 전에 그 순서대로 배치한다. 후보 위치는 배열 인덱스이며 DB 커서와 혼합하지 않는다. | 앞 후보 탈락 뒤 보충, 동점·중복 ID 처리, 후보 묶음 소진과 전역 검색 소진 구분, 범위 밖 후보 정보 비노출 |
| 전체 전사 | `InternalTranscriptSyncQueryDao.findSegmentsAfter`에 선택적 `throughSequence`를 추가한다. 기존 호출은 기본 null로 유지한다. 새 서비스는 최초 `findUpdate.maxSequence`를 사용하고 이어 읽기는 요청의 상한과 마지막 순번을 사용한다. `limit + 1`로 잘림을 확인한다. | 새 발화 추가·빈 전사·순번 간격·같은 페이지 재시도·상한 초과 입력·턴/노트 카드 거절 |
| 안건·원본 명제 | 안건의 현재 소속 의미는 `NoteAgendasHandler`·`Agenda.without`를 재사용한다. `ProposalQueryDao`에 노트/ID/판·currentOnly·종류·ID 위치·한도 조회를 추가한다. 명제의 최신 판은 기존 `findHeads` 서브쿼리를 재사용한다. 인용은 선택한 명제의 판 ID에만 페이지 조회한다. | 철회된 소속 제외, 원본 판과 승인 판 구분, 알려진 ID 직접 조회, 전사 인용의 실제 노트·화자, note 카드 밖 원문 차단 |
| 원본 명제 관계 | `RelationEventQueryDao`에서 끝점·종류·방향·ID 위치·한도를 적용한 원장 조회를 추가한다. 현재 상태의 접기는 `RelationEvent.open`을 재사용한다. 현재 상태를 판정할 관계 키를 먼저 제한하고 그 키의 열림/닫힘 사건만 읽는다. | ASSERTED 이후 INVALIDATED/WITHDRAWN, 재개방, 판정 당시 끝점 판 유지, 이력 포함을 이력 전용으로 해석하지 않음 |
| 승인 지식·다중 홉 | `ProjectKnowledgeQueryDao.itemPage/itemsByIds/relationsTouching`에 필요한 원본 조건·범위·관계 ID 위치를 추가한다. 기존 BFS를 `ProjectKnowledgeTraversalHandler`로 추출하고 기존 서비스와 새 서비스가 함께 사용한다. 새 경로는 반환 관계·방문 노드·다음 frontier를 구분하고 대상 필터를 확장 WHERE에 넣지 않는다. | 두 홉 뒤 목표, 고차수 이어 읽기, 순환·합류, 방향/종류, 승인 버전 충돌, 경로 노드의 권한, 한도·미확인 범위 |
| 근거 묶음·사람 | 선택된 ID에 대해 기존 `nodeOrigins/taskOrigins/sources/evidenceByIds`, 명제 인용, `AssigneeHandler`와 화자 지정 조회를 순차 조립한다. 근거는 별도 페이지로 제한하고 원본 타입의 DTO를 유지한다. | 무제한 일대다 조인 방지, 담당자와 발언자 구분, 동명이인·미지정 라벨 보존, 잘린 근거를 완전하다고 표시하지 않음 |
| 회의 간 연결 | 기존 최근 N 경로는 유지한다. 새 경로는 `EndedMeetingQueryDao`에서 헤더만 `(startedAt DESC, noteId DESC)` 페이지 조회하고, 출발 노트 하나의 callback을 Querydsl로 한 건씩 읽는다. 기존 Reader와 `ProjectMeetingLinkAssembly.connections`를 재사용하고 선택한 연결 끝점의 현재 head와 callback이 선택한 정확한 명제 판·승인 대상·안건 ID/출처만 읽는다. | 카드 조건을 헤더 한도 전에 적용, 이전 성공 결과·0건 교체, callback 조회 예산과 기존 요청 위치, 연결 배열 페이지 재시도, 앞선 회의·철회·ref 의미 유지 |

각 원본의 API는 기존 DTO를 재사용하거나 전용 Response로 변환한다. 하나의 거대한 nullable 필드 Node나 새 그래프 저장 모델을 계약으로 만들지 않는다. 신규 공개 enum은 `ExposedEnumContractTest`, 신규 예외가 꼭 필요하면 전역 매핑 검사까지 함께 수정한다.

### 원본 위치와 목표 탐색의 구체적인 계약

- 명제·승인 지식 후보는 동일 길이의 `candidateIds`와 `candidateRevisions` 배열로 기존 판을 전달한다. 긴 후보 배열은 쉼표로 구분해 기본 HTTP 요청 줄 한도 안에서 보낸다. `nextCandidateIndex`로 재개하며 lookahead를 포함할 수 있는 `examinedThroughCandidateIndex`를 재개 위치로 사용하지 않는다.
- 승인 지식 목록의 `currentOnly=false`는 끝난 노드와 현재 할 일 기록을 함께 읽는다. 과거 할 일 판은 알려진 ID와 revision으로 직접 읽는다. 현재 원본 후보가 없다고 과거 판의 부재를 선언하지 않는다.
- 관계의 `stopOnTarget=true`는 루트부터 첫 일치 frontier에서 멈추는 기본 동작이다. false는 목표 일치를 모으며 깊이·한도까지 계속한다. LIMIT/NODE_LIMIT 부분 페이지에도 읽은 끝점의 일치를 보존한다. 모든 continuation의 `remainingHops`와 상대 `hopOffset`을 소비자가 이어 처리한다.
- 회의 연결은 출발 노트의 outgoing 연결이다. 들어오는 변경을 모으려면 허용된 회의 목록을 이어 읽으며 다른 출발 회의도 조회한다. callback 탐색 예산을 다 쓰면 기존 `(createdAt, requestId)` 앞에서 재개한다. 성공 callback은 `requestId`·`summaryRequestId`·`phase`와 `afterLinkIndex`로 재개하며 meetingLinks·agendaLinks·conflicts 순서다. 이 ID는 기존 분석 요청 ID이고 새 버전이나 고정 스냅샷이 아니다.
- 관계 DAO 호출 수와 callback 조회 수를 제한한다. 시간 예산은 호출 사이에서 확인하며 실행 중인 SQL을 강제로 끊지 않는다. 근거·안건 출처는 별도 페이지로 읽는다.

### 1. 제한 조회의 공통 값과 원본 읽기

- 종류별 참조와 원본 조건·정렬·coverage 값을 정의한다. 관련성은 순서 있는 참조만 받는다.
- 범위는 프로젝트와 허용 노트 집합으로 표현하고, 현재 카드가 프로젝트의 모든 노트를 허용하는지 구분한다. 프로젝트 할 일 접근과 노트 원문 접근을 혼동하지 않는다.
- 노드·관계의 제한 조회를 DAO에 추가한다. 승인 지식과 원본 명제, 소속·인용·의미 관계, 사용자·손님·화자 라벨을 구분한다. 원문은 그대로 반환한다.
- 기존 안건·명제·승인 지식·회의 간 연결 callback을 읽어 실제 소속과 출처를 연결한다. 새 관계는 추론하지 않는다.
- 검증: `./gradlew :core:compileKotlin :persistence:compileKotlin`과 신규 DAO 통합 검사.
- 되돌리기: 새 조회 포트·구현만 되돌린다. 원본 저장 방식은 바뀌지 않는다.

### 2. 기존 페이지 위치와 순차 확장

- 기존 읽기 트랜잭션 규약을 따른다. 추가 락·격리 수준·반복 재조회·검증 계층을 만들지 않는다.
- 기존 `AgentScopeHandler`·`AgentApiAccessHandler`가 확인한 범위와 기존 페이지 위치를 재사용한다. 같은 검사를 새 계층에서 반복하지 않는다.
- 목록에는 원본 조건 뒤 정렬·한도를 적용한다. 후보 조회에는 입력 순서를 유지하고 탈락한 후보 뒤까지 검사해 페이지를 채운다.
- 관계 확장은 기존 순차 탐색과 방문 관리를 재사용한다. 탐색 경로 필터와 목표 필터를 분리한다. 이어 읽기는 관계 ID 등 기존 위치를 사용하며 별도 소비형 상태를 만들지 않는다.
- 한도 때문에 이어갈 수 없으면 미확인 범위와 종료 이유를 표시한다. 실패를 전체 읽기 완료로 표시하지 않는다.
- 전사는 최초 끝 순번 이하만 읽고 마지막 반환 순번으로 이어 읽는다. 경계 밖 새 발화는 상한에 포함하지 않는다. 읽기를 위해 새 버전을 만들지 않는다.
- 검증: `./gradlew :core:test --tests '*AgentQuery*'`와 신규 서비스 통합 검사.
- 되돌리기: 새 유스케이스·Handler를 되돌린다. 페이지가 소비하는 DB 상태는 없다.

### 3. 추가 REST 계약과 실제 HTTP 흐름

- 사용 중인 내부 경로를 유지하고 새 v2 Controller·DTO를 추가한다. 현재 정본과 맞지 않는 옛 사전 안건 CRUD는 위 제거 범위를 따른다. `requestedBy`·`turnId` 가드와 원본 소속 검사를 적용한다.
- 응답은 기존 approvalVersion·revision, 입력 후보 위치·검사 범위·끝 순번·도달 깊이·잘림·종료 사유·페이지 위치를 제공한다. 후보 묶음 소진을 전역 부재로 표시하지 않는다.
- 선택한 항목의 근거와 연결 자료는 별도 예산으로 읽고 중간 경로를 보존한다.
- 문서화 목은 공유 슬라이스에 등록하고, 핵심 입력 오류와 충돌 계약을 함께 생성한다.
- 검증: `./gradlew :api:test --tests '*InternalAgentQueryControllerDocsTest' :test --tests '*AgentQuery*'`.
- 되돌리기: 추가 Controller를 제거하면 기존 소비자만 남는다.

### 4. 대규모 자료·페이지·소비자 pair 검증

- 고차수·순환·합류·두 홉 뒤 목표를 가진 합성 자료로 이어 읽기와 경로 보존을 검사한다.
- 기존 턴·카드·소속 가드, 기존 승인 버전 충돌, 후보 필터·순서와 같은 페이지 위치의 재시도를 검사한다.
- 전사 끝 순번 뒤 append가 기존 읽기의 범위를 늘리지 않는지 검사한다. 내용·화자 전체의 과거 상태를 고정한다고 단언하지 않는다.
- 같은 자료에서 기존 전건 업무 조회와 추가 제한 조회의 DB 반환량·SQL 수·응답량·지연을 비교하고 실행 계획의 실제 검사량을 기록한다.
- chatbot %8에 생성 계약과 실제 요청·응답 예시를 전달해 AI DTO 파싱과 continuation 의미를 pair 검사한다. AI 구현 자체는 APP-1160에 남긴다.
- 검증: 관련 통합·API 검사와 아래 마지막 관문.
- 되돌리기: 테스트 자료는 Testcontainers에만 저장한다. 운영 데이터를 변경하지 않는다.

## 마지막 관문

`./gradlew spotlessCheck build`를 변경 완료 후 전체 실행하고, REST 계약은 별도로 `./gradlew clean openapi3`로 생성한다. 새 operation·오류·보안·schema와 기존 public 계약 차이를 확인한다. WebSocket 계약 변경은 없으므로 asyncapi 검증은 추가하지 않는다.

로컬 Java 25는 `/Users/min/.sdkman/candidates/java/25.0.4+1.1-librca`에 있다. 필요 시 이 경로를 `JAVA_HOME`으로 지정한다. Docker 엔진은 사용 가능하다. CI 테스트는 저장소 변수에 따라 생략될 수 있으므로 로컬 결과를 근거로 삼는다.

## 안 하는 것

새 그래프 DB, server 벡터 색인, AI 모델·reranker 선정, AI의 도구 루프·보충·최종 답변 변경, 조회용 지문·버전 원장·스냅샷·기록, 추가 락·강제 격리 수준·중복 검증 계층, 턴 간 캐시, 원문 마스킹·재작성·공통 정규화, 쓰기 멱등성 재설계, web UI 변경은 하지 않는다. 공개 API와 현재 사용하는 내부 소비자를 교체하지 않는다. 폐기한 사전 안건 CRUD의 제거 범위는 위 표를 따른다.

## 최신 dev 대비 병합 준비

실제 dev/PR 병합은 보류하고 최신 dev를 기반으로 한 별도 준비 WT에서 기존 APP 변경을 재적용한다. 기존 APP 브랜치와 실험 SHA는 보존한다. public API·정본 v1 재연결·설정 기본값은 최신 dev를 기준으로 검사한다.

회의 연결은 RELATIONS→SUMMARY→LINKS 세 단계로 원본을 선택한다. 예산 소진 시 응답의 phase·기존 요청 위치·이미 선택한 requestId를 유지한다. 연결 페이지에는 두 원본 ID와 LINKS를 전달하고, null도 최초 원본 없음으로 유지한다. SUMMARY의 명시적 빈 연결은 정본이고 칸이 없는 옛 결과만 RELATIONS를 쓴다. 같은 회의 안건의 실제 ordinal과 ref→기존 안건 ID 매핑을 사용한다. 정확한 판·승인 대상·conflicts 판정은 v1과 공유한다. 이 v2는 지정한 callback 원본의 outgoing이며 삭제 후 전용 재연결 결과를 합친 정본 주변 조회를 대체하지 않는다.

워크스페이스 표시 이름 조인과 선택 라벨·참여자 제한을 함께 유지한다. 할 일 과거 판은 프로젝트의 workspaceId로 담당 이름을 푼다. 전사 맥락의 새 소비자는 폐기 포트 대신 정본 AgendaRepository를 사용한다. 삭제 후 승인 출처의 noteId·noteTitle null과 프로젝트 기준 조회를 유지한다.

준비 결과에는 새 전체 gate·clean OpenAPI·계약 차이·피어리뷰 증거를 기록한다. 기존 이미지의 pair 결과를 새 준비 코드의 결과로 옮기지 않는다. AI 소비 전환과 실제 pair 재실행은 AI 담당과 별도로 확인한다.

예산 1회 회귀에서 재개 정체를 확인한 뒤, SUMMARY 단계에서는 고정 RELATIONS 복원을 미루고 LINKS에서 `selectedCallbacks`로 두 ID를 단일 제한 조회한다. 복원도 기존 callback 예산에 포함한다. 예산이 소진되면 원본 ID와 LINKS·배열 위치를 유지해 다음 요청에서 복원한다.

최신 docs 대비 public 요청·응답 구조와 도달 스키마는 동일하다. 생성물에는 여섯 public 경로의 매개변수 설명문 차이만 있어 byte 동일로 기록하지 않는다. web의 기능·타입 변경은 없다.
