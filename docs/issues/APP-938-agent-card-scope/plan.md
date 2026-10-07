# 에이전트 내부 경로의 대화 카드 범위 제한 — 구현 순서

- 이슈: [APP-938](https://linear.app/minswon/issue/APP-938)
- spec: docs `docs/app-938/agent-card-scope:projects/PRO-56-인앱-에이전트-도구와-컨텍스트/spec/APP-938/spec.md` @ `b899ce3`
- 프로젝트 브랜치: `pro-56/인앱-에이전트-도구와-컨텍스트` ← `dev`
- APP 브랜치: `feat/app-938/agent-card-scope` ← `pro-56/인앱-에이전트-도구와-컨텍스트`
- 병합: APP → PRO는 **GitHub PR로 squash**(사용자 결정 — 하네스 기본인 `merge-worktree.sh`와 다르다). PRO → `dev`는 rebase PR. 둘 다 마지막 관문 통과 뒤
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 에이전트 내부 경로의 성공 응답·경로·파라미터는 그대로이고, 오류 코드 `AGENT_SCOPE_DENIED` 하나가 늘어난다. 목록·검색은 카드 턴에서 결과가 좁혀질 뿐 모양이 같다. 공개 경로와 web 사본은 영향 없다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec에 수치가 없다. 범위 판정은 턴당 USER 행 하나와 카드 노트들의 프로젝트 조회가 더해진다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 확인했다. 가드는 `AgentApiAspect`·`AgentApiAccessHandler` 한 곳이고, 애너테이션(`AgentApi.kt`)을 쓰는 컨트롤러는 8개다(`Internal*AgentController` 7개 + `InternalNoteResultMailController`). 범위는 USER 행 `scope`(`ScopeRef` NOTE·PROJECT)에 이미 저장돼 있어 마이그레이션이 없다. 노트는 모두 프로젝트에 속한다(`Note.projectId` non-null). 누락 검사는 `AgentApiCoverageTest`를 넓힌다. 새 예외는 `BaseExceptionMappingTest`, 새 노출 코드는 `ExposedEnumContractTest`가 본다 |
| 되돌리기 | 복구 비용은 얼마인가 | 데이터 변경이 없다. 코드 revert로 돌아간다 |
| 사람에게 물은 것 | spec의 열린 질문에 답이 났나 | 열린 질문 없음. 범위 규칙·병합 방식은 사용자가 정했다 |

## 건드리는 것

`K` = `src/main/kotlin/com/heymoa`.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `K/agentchat/application/AgentScopeHandler.kt` | (신규) | 턴의 USER 행 `scope`를 읽어 허용 집합(노트, 프로젝트)을 만든다. 노트·프로젝트·할 일 판정, 목록용 프로젝트 필터. 카드 없음 = 전체 허용 |
| `K/agentchat/presentation/api/AgentApi.kt` | `@AgentRead`, `@ApprovedAgentWrite(operation, perItem)` | 범위 판정 대상(`AgentScopeTarget`: NOTE·PROJECT·TASK·WORKSPACE·NONE)과 그 값을 담은 경로 변수 이름 |
| `K/agentchat/presentation/api/AgentApiAspect.kt` · `K/agentchat/application/AgentApiAccessHandler.kt` | 승인·턴·도구 짝·해시 | 도구 짝 검사 뒤, 해시 바인딩 앞에 범위 검사. 읽기도 같은 자리 |
| `K/agentchat/presentation/api/AgentWriteRunner.kt` | 항목별 실행 | W1·W2 항목마다 범위 검사, 범위 밖이면 그 항목만 실패 결과 |
| `K/agentchat/application/exception/AgentScopeDeniedException.kt` · `AppErrorType` · `GlobalExceptionHandler` | — | `AGENT_SCOPE_DENIED`(403) |
| 8개 에이전트 컨트롤러 | 애너테이션만 | 경로마다 범위 대상 선언. 워크스페이스 목록·R1 검색·프로젝트 목록은 `AgentScopeHandler` 필터로 결과를 좁힌다 |
| `T/agentchat/presentation/api/AgentApiCoverageTest.kt` | 애너테이션·파라미터 검사 | 범위 대상 선언과 그 경로 변수가 실제로 있는지까지 검사 |

배치 결정: 범위 판정은 승인·턴을 소유한 `agentchat`에 둔다. 할 일→프로젝트 풀기는 `project`의 조회를 Handler로 불러 쓴다(Service→Service 금지).

## 순서

### 1. 범위 판정기와 오류 코드

- 바꾸는 것: `AgentScopeHandler`, `AgentScopeDeniedException`, `AGENT_SCOPE_DENIED` 매핑
- 검증: `./gradlew test --tests '*AgentScopeHandler*' --tests 'BaseExceptionMappingTest' --tests 'ExposedEnumContractTest'` — 카드 없음/프로젝트 카드/노트 카드/여러 카드 조합별 허용·거절, 노트 카드가 같은 프로젝트의 다른 노트를 허용하지 않음
- 되돌리기: revert

### 2. 가드 연결과 경로 선언

- 바꾸는 것: 애너테이션 확장, aspect의 범위 검사(쓰기는 도구 짝 뒤·해시 앞), 8개 컨트롤러 선언, 누락 검사 확장
- 검증: `./gradlew test --tests '*AgentApi*' --tests '*AgentController*' --tests '*InternalNoteResultMail*'` — 노트 카드 턴에서 다른 프로젝트 할 일 수정·다른 노트 읽기 거절(서비스 미호출), 프로젝트 카드 턴의 그 프로젝트 노트·할 일 쓰기 통과, 카드 없는 턴 전체 허용, 범위 밖 거절 뒤 같은 승인으로 범위 안 요청이 통과(해시에 안 묶임), 다음 턴에서 카드를 바꿔도 재개 쓰기는 승인 턴 범위
- 되돌리기: revert

### 3. 일괄 쓰기와 목록 좁히기

- 바꾸는 것: `AgentWriteRunner` 항목별 범위 검사, R1 검색·워크스페이스 할 일 목록·프로젝트 목록 결과 좁히기
- 검증: `./gradlew test --tests '*InternalProjectAgentController*' --tests '*InternalWorkspaceAgentController*' --tests '*GetAgentTasks*'` — W1에 범위 밖 항목이 섞이면 그 항목만 `AGENT_SCOPE_DENIED`, 나머지 반영. 카드 턴의 검색·목록이 범위 안만
- 되돌리기: revert

## 마지막 관문

3단계 뒤 `./gradlew spotlessCheck build`를 통째로 돌린다. CI는 `CI_TESTS=true`일 때만 테스트를 돌아 이 로컬 실행이 사실상 유일한 테스트 관문이다.

그다음 `./gradlew clean openapi3`로 계약을 만들어 docs `main`의 `openapi3-server.yml`에 **이번 변경분(오류 코드)만** 병합한다(다른 브랜치의 공개 경로를 지우지 않게, APP-927 때와 같은 방식). `agent-chat-flow.md` §3 에이전트 읽기·쓰기 줄에 카드 범위를 더한다. 그 뒤 APP → PRO PR을 연다.

## 안 하는 것

- 에이전트 안내 문구 — APP-929
- 기존 지도·지식 읽기의 범위 제한 — spec이 제외
- `product/` 정의 수정
