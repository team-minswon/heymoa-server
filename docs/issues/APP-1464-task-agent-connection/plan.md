# 할 일 이력 판에 연결, 목록 항목에 외부 에이전트 변경 — 커밋 둘

- 이슈: [APP-1464](https://linear.app/minswon/issue/APP-1464) — 상위 [APP-1369](https://linear.app/minswon/issue/APP-1369)(web)
- spec: docs `projects/PRO-68-에이전트-검색과-할-일-데스크톱-CLI/spec/APP-1369/spec.md` §1 (#311)
- 코드 기준: heymoa-server `dev` @ `01cb1e8a`
- 브랜치: `feature/app-1464-task-agent-connection` ← `dev`
- 검증: `./gradlew spotlessCheck build`, `./gradlew clean openapi3` 경로 수 그대로

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 발행한 약속과 어긋나나 | 응답 필드 둘이 는다(선택·nullable). 경로는 그대로다. **`ProjectTaskResponse` 는 web 목록뿐 아니라 앱 안 에이전트 내부 경로(`InternalProjectAgentController`·`AgentTaskCandidatesResponse`)도 같이 쓴다** — 같은 필드가 그쪽에도 실린다. ai 는 모르는 필드를 무시한다(pydantic extra 허용, 계약 README §3). 이력 응답(`ProjectTaskRevisionResponse`)도 앱 안 에이전트의 이력 읽기가 같이 써서 `connection` 이 그쪽에도 실린다. 그 DocsTest 들의 응답 필드 문서도 같이 고치고, 두 필드의 문서는 api 시험 지원 코드 `TaskChangeDocumentation` 한곳에 둔다 |
| 실측 | 근거 숫자 | 목록 쿼리에 왼쪽 조인 둘이 는다. 판 이력 표는 `(task_id, revision)` 유일 인덱스가 있어 지금 판 한 행을 인덱스로 찾는다. 재지 않았다 |
| 경계 | 호출자·테스트 더블 | `ProjectTaskResult`·`ProjectTaskRevisionResult` 를 직접 만드는 테스트(DocsTest 셋)는 새 필드를 기본값 null 로 두면 그대로 컴파일된다 |
| 되돌리기 | 복구 비용 | 읽기 응답 필드만 는다. revert 로 원상복구 |
| 사람에게 물은 것 | spec 의 열린 질문 | 없다(H1~H3 사용자 결정) |

## 이 plan 이 정한 것

| # | 정한 것 | 버린 것 |
|---|---|---|
| Q1 | 이력의 연결 이름은 판을 읽은 뒤 외부 에이전트 판의 `delegationId` 로 연결 이름을 한 번 더 읽는다(쿼리 하나) | 판 조회에 조인: 판 엔티티를 통째로 읽는 지금 쿼리(`selectFrom`)를 튜플로 바꿔야 해 변경이 커진다. 한 할 일의 판은 많지 않다 |
| Q2 | 목록은 `tasksWhere` 한 곳에서 지금 판(`revision = task.revision`)과 그 연결을 왼쪽 조인한다. 목록·조건 조회·후보·미완료 조회가 모두 이 함수를 지나 같은 값을 갖는다 | 목록마다 따로: 같은 할 일이 경로마다 다르게 보인다 |
| Q3 | core DTO 는 `ProjectTaskResult.externalAgentChange: ExternalAgentChange?`·`ProjectTaskRevisionResult.connection: TaskChangeConnection?` 이고 기본값 null 이다 | 필수 인자: 결과를 직접 만드는 테스트·코드가 모두 바뀐다 |

## 무엇을 건드리나

| 파일 | 무엇으로 바뀌나 |
|---|---|
| core `project/application/dto/ProjectTaskResult.kt` · `ProjectTaskRevisionResult.kt` | 새 필드와 값 타입 |
| persistence `project/infra/persistence/ProjectTaskQueryDaoImpl.kt` | 이력의 연결 이름 읽기, 목록의 지금 판·연결 조인 |
| api `project/presentation/api/dto/ProjectTaskResponse.kt` · `ProjectTaskRevisionResponse.kt` | 응답 필드 |
| api 테스트 `ProjectTaskControllerDocsTest` · `InternalProjectAgentControllerDocsTest` · `InternalAgentQueryControllerDocsTest` | 응답 필드 문서 |
| 루트 테스트 `ProjectTaskQueryDaoIT` | 이력 연결·목록 표시·멤버가 고친 뒤 사라짐 |

## 순서

### 1. 이력 판의 연결
- 검증: `ProjectTaskQueryDaoIT` — 외부 에이전트 판에만 연결 ID·이름, 멤버 판은 null. DocsTest 로 계약
### 2. 목록 항목의 외부 에이전트 변경
- 검증: `ProjectTaskQueryDaoIT` — 지금 판이 외부 에이전트면 연결 이름·시각, 멤버가 이어 고치면 null, 워크스페이스·프로젝트 목록 둘 다

## 마지막 관문

`./gradlew spotlessCheck build`, 그 뒤 `./gradlew clean openapi3` 경로 수가 그대로(159)인지 본다.

## 안 하는 것

- web 화면(APP-1369), docs 미러·web 사본 동기화 — 병합 뒤 같은 흐름에서
- 앱 안 에이전트(`AGENT_CHAT`) 판의 별도 표시 — 이력의 `changeSource` 로 이미 가른다
