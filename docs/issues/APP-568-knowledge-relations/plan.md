# 승인 관계의 홉 제한 확장 조회 — 구현 순서

- 이슈: [APP-568](https://linear.app/minswon/issue/APP-568)
- spec: docs `origin/docs/pro-34/specs:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-568/spec.md` @ `949261e`
- 프로젝트 브랜치: `pro-34/회의-결과-확정과-프로젝트-연결` ← `dev`
- APP 브랜치: `feat/app-568/knowledge-relations` ← `pro-34/회의-결과-확정과-프로젝트-연결`
- 병합: APP → PRO 는 `merge-worktree.sh` squash, PRO → `dev` 는 rebase (프로젝트 마감 때 PR 하나)
- 검증: `./gradlew spotlessCheck build`

AI 가 승인 지식 그래프를 여러 단계 거슬러 읽을 길을 연다. 지금은 항목 하나의 직접 관계만 읽을 수 있고
그마저 프로젝트 전체를 메모리에 올린다. 끝나면 frontier 항목 묶음 하나를 요청 한 번으로 정해진 홉만큼
넓히고, 기존 목록·상세도 DB 에서 잘라 온다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. docs `contracts/specs/openapi3-server.yml` @ `949261e` 에 `/knowledge/` 경로는 `concept-summary`·`items`·`items/{itemId}` 셋뿐이고 `relations` 는 없다. 새 경로가 기존 경로와 겹치지 않고 응답 스키마도 안 건드린다. ai 로 나가는 요청의 필드 추가는 `openapi3-ai.yml` 쪽이 원본이라 이 레포가 생성하지 않는다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 맞다. `ListProjectKnowledgeService:19` 와 `GetProjectKnowledgeService:21` 이 둘 다 `ReadProjectKnowledgeHandler` 를 부르고, 그 안 `:33-35` 가 `dao.items/relations/evidence(projectId)` 로 프로젝트 전체를 읽은 뒤 `knowledgePage` 가 Kotlin 에서 자른다. 끝점 인덱스 `idx_approved_knowledge_relations_source`·`_target` 과 `idx_approved_knowledge_items_project` 는 V46 에 이미 있다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `ReadProjectKnowledgeHandler` 호출자 여섯 중 넷(`CaptureProjectSummaryRequestHandler`·`CaptureProjectComparisonRequestHandler`·`ReadMeetingApprovalBasisHandler`·`ReadProjectKnowledgeService`)은 전체 스냅샷이 실제로 필요해 그대로 둔다. `knowledgePage` 호출자는 목록·상세 둘뿐이라 파일째 지운다. 마이그레이션은 없다. ai 요청 DTO 를 만드는 곳은 `DispatchAgentChatHandler` 하나이고 테스트는 `AgentChatAiClientIT` 가 생성자만 부른다 |
| 되돌리기 | 복구 비용은 얼마인가 | 전부 읽기 경로라 데이터가 안 바뀐다. 새 경로는 커밋 revert 로 사라지고, 페이징 이전은 응답이 같아 소비자가 못 느낀다. 되돌릴 수 없는 지점이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 났다. 오류 판정(판 → 존재 → 형식)은 ai 세션과 맞춰 확정했고 spec 「전부 거절하는 자리」에 있다. `requestedByUserId` 를 별도 이슈로 내지 않고 이 이슈에 넣는 것은 사용자가 정했다(Linear ② 댓글) |

**spec 문장 하나는 자리를 바꿔 구현한다.** spec 은 `hops`·`limit` 이 상한을 넘는 경우까지 "요청 DTO 의
Bean Validation" 이 막는다고 적었는데, 상한은 `application.yml` 이 정본이라 `@Max` 같은 컴파일 상수로는
읽을 수 없다. 형식(`@Min(1)`·비지 않은 frontier·TSID)은 Bean Validation 이 그대로 보고, **설정 상한
초과만 서비스에서 `BaseException` 으로 거절한다.** 나가는 응답은 양쪽 다 400 `BAD_REQUEST` 로 같고 새
오류 코드도 안 만든다. 같은 방식의 선례가 `GetTranscriptAnalysisSnapshotService:29` 다. 자리를 바꾼
사실은 Linear ③ 댓글에 남긴다.

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/agentchat/infra/ai/dto/AgentChatMessageApiRequest.kt` | `requestedBy` 는 표시 이름 | `requestedByUserId: String` 을 나란히 싣는다 |
| `src/main/kotlin/com/heymoa/agentchat/infra/ai/dto/ResumeApprovalApiRequest.kt` | 같음 | 같음 |
| `src/main/kotlin/com/heymoa/agentchat/application/DispatchAgentChatHandler.kt` | `start`·`resume` 가 `requestedBy` 만 받는다 | 두 메서드가 사용자 ID 를 하나 더 받아 채운다 |
| `src/main/kotlin/com/heymoa/agentchat/application/SendAgentChatMessageService.kt` | `userId` 를 이미 들고 있다 | 그 값을 `DispatchAgentChatHandler` 에 넘긴다 |
| `src/main/kotlin/com/heymoa/agentchat/application/ResolveToolApprovalService.kt` | 같음 | 같음 |
| `src/main/kotlin/com/heymoa/project/application/ReadProjectKnowledgeHandler.kt` | `invoke` 가 접근 확인·판 고정·전체 읽기를 한 번에 한다 | 접근 확인과 판 고정을 `require(...)` 로 떼어 `Project` 를 돌려주고, `invoke` 가 그것을 부른다 |
| `src/main/kotlin/com/heymoa/project/application/ProjectKnowledgeQueryDao.kt` | 프로젝트 전체를 읽는 셋 | 페이지·ID 묶음·끝점 조건 조회를 더한다 |
| `src/main/kotlin/com/heymoa/project/infra/persistence/ProjectKnowledgeQueryDaoImpl.kt` | Querydsl 튜플 select 셋 | 더한 메서드를 같은 방식으로 구현한다 |
| `src/main/kotlin/com/heymoa/project/application/ListProjectKnowledgeService.kt` | 전체 읽고 `knowledgePage` | `require` + DAO 페이지 |
| `src/main/kotlin/com/heymoa/project/application/GetProjectKnowledgeService.kt` | 전체 읽고 `knowledgePage` 둘 | `require` + DAO 페이지 둘 |
| `src/main/kotlin/com/heymoa/project/application/ProjectKnowledgePaging.kt` | 메모리 페이저 | 삭제 |
| `src/main/kotlin/com/heymoa/project/presentation/api/ProjectKnowledgeController.kt` | GET 셋 | `relations` GET 하나를 더한다 |
| `src/main/kotlin/com/heymoa/project/application/ExpandProjectKnowledgeRelationsService.kt` | (신규) | 홉마다 질의 하나로 도는 유스케이스 |
| `src/main/kotlin/com/heymoa/project/application/dto/RelationDirection.kt` | (신규) | `OUTGOING`·`INCOMING`·`BOTH` |
| `src/main/kotlin/com/heymoa/project/application/dto/ProjectKnowledgeRelationsResult.kt` | (신규) | 판·홉 붙은 관계·끝점 항목·잘림 |
| `src/main/kotlin/com/heymoa/project/application/dto/ProjectKnowledgeQueries.kt` | 목록·상세 질의 | 관계 질의를 더한다 |
| `src/main/kotlin/com/heymoa/project/application/exception/ProjectKnowledgeTraversalInvalidException.kt` | (신규) | 설정 상한 초과. `when` 분기를 두지 않아 `BAD_REQUEST` 로 떨어진다 |
| `src/main/kotlin/com/heymoa/project/infra/ProjectKnowledgeTraversalProperties.kt` | (신규) | 홉·관계 수·frontier 크기 상한 |
| `src/main/resources/application.yml` | | 위 Properties 가 읽을 접두어 블록 |
| `src/main/kotlin/com/heymoa/project/presentation/api/dto/ProjectKnowledgeRelationsRequest.kt` | (신규) | query DTO. `@ModelAttribute` |
| `src/main/kotlin/com/heymoa/project/presentation/api/dto/ProjectKnowledgeRelationsResponse.kt` | (신규) | 응답 DTO. 관계 원소에 `hop`, 근거 없음 |
| `src/test/kotlin/com/heymoa/support/docs/ExposedEnumContractTest.kt` | 노출 enum 목록 | `RelationDirection` 을 못박는다 |
| `src/test/kotlin/com/heymoa/project/presentation/api/ProjectKnowledgeControllerApiTest.kt` | 목록·상세·요약 | 관계 확장 케이스를 더한다 |
| `src/test/kotlin/com/heymoa/project/presentation/api/ProjectKnowledgeControllerDocsTest.kt` | 세 경로의 계약 | 관계 경로의 성공·409·404·400 을 더한다 |
| `src/test/kotlin/com/heymoa/agentchat/infra/ai/AgentChatAiClientIT.kt` | 요청 DTO 를 만든다 | 새 필드를 채운다 |

**응답 DTO 를 새 파일에 둔다.** 기존 `ProjectKnowledgeResponse.kt` 에 붙이면 한 파일이 여덟 클래스가
된다. 이 조회는 근거를 안 실어 필드 구성이 달라 재사용할 것도 없다.

**`RelationDirection` 은 `application/dto` 에 둔다.** 같은 자리의 `KnowledgeReferenceType` 이 선례이고,
요청 query 로 외부에 노출되므로 `ExposedEnumContractTest` 가 값 집합을 못박는다.

**끝점 항목은 근거를 읽되 응답에 안 싣는다.** DAO 는 `items(projectId)` 와 같은 코드로 근거를 채우고,
관계 응답 DTO 에 `evidence` 필드를 두지 않는다. 항상 빈 리스트가 들어 있는 필드를 만들지 않기 위해서다.

## 순서

### 1. ai 요청에 사용자 ID 싣기

- 바꾸는 것: `AgentChatMessageApiRequest`·`ResumeApprovalApiRequest` 에 `requestedByUserId` 를 더하고,
  `DispatchAgentChatHandler.start`·`resume` 이 그것을 받는다. `SendAgentChatMessageService` 와
  `ResolveToolApprovalService` 는 이미 `userId` 를 들고 있으므로 그대로 넘긴다. `AgentChatAiClientIT`
  의 요청 생성 두 자리를 채운다.
- 검증: `./gradlew test --tests '*AgentChat*' --tests '*ToolApproval*'`
- 되돌리기: 이 커밋만 revert 하면 원상복구된다. ai 는 모르는 필드를 무시한다

### 2. 접근 확인과 판 고정을 읽기에서 떼기

- 바꾸는 것: `ReadProjectKnowledgeHandler` 에 `require(userId, workspaceId, projectId, approvalVersion)`
  를 만들어 멤버 확인·프로젝트 조회·판 비교만 하고 `Project` 를 돌려준다. 기존 `invoke` 는 그것을 부른
  뒤 DAO 셋을 읽는다. 동작은 안 바뀐다.
- 검증: `./gradlew test --tests '*ProjectKnowledge*' --tests '*MeetingApproval*'`
- 되돌리기: revert 로 끝난다. 호출자 계약이 안 바뀐다

### 3. 목록을 DB 에서 자르기

- 바꾸는 것: DAO 에 `itemPage(projectId, currentOnly, after, limit)` 와
  `itemExists(projectId, itemId, currentOnly)` 를 더한다. `ListProjectKnowledgeService` 가
  `require` 로 판을 고정하고 DAO 를 부른다. `hasMore` 는 `limit + 1` 행을 읽어 판정한다.
- **커서가 그 집합에 없으면 400 을 유지한다.** 지금 `knowledgePage` 가 `ProjectKnowledgePageInvalidException`
  으로 내는 응답이고 `ProjectKnowledgeControllerApiTest` 가 단언한다. `id > after` 만 걸면 모르는 커서가
  조용히 첫 페이지를 낸다. 그래서 `itemExists` 를 먼저 본다
- 검증: `./gradlew test --tests 'ProjectKnowledgeControllerApiTest'`
- 되돌리기: revert 로 끝난다

### 4. 상세를 DB 에서 자르기

- 바꾸는 것: DAO 에 `relationsOfItem`·`relationOfItemExists`·`evidenceOfItem`·`evidenceOfItemExists` 를
  더한다. 근거 집합은 지금과 같이 그 항목의 근거와 그 항목에 닿은 **모든** 관계의 근거를 합친 것이고,
  두 조인 표를 `JPAExpressions` 서브쿼리로 걸어 DB 에서 만든다. `GetProjectKnowledgeService` 가
  `require` + DAO 로 바뀌고, `ProjectKnowledgePaging.kt` 를 지운다.
- `relationLimit`·`evidenceLimit` 이 0 이면 그 목록을 안 읽는 지금 동작을 유지한다
- 검증: `./gradlew test --tests 'ProjectKnowledgeControllerApiTest' --tests '*ProjectKnowledge*'`
- 되돌리기: revert 로 끝난다. 응답 모양이 같아 소비자 영향이 없다

### 5. 관계 확장 조회 열기

- 바꾸는 것: `application.yml` 블록과 `ProjectKnowledgeTraversalProperties`, `RelationDirection`,
  질의·결과 DTO, `ProjectKnowledgeTraversalInvalidException`, DAO 의
  `relationsTouching(projectId, itemIds, direction, kinds, currentOnly, limit)` 와
  `itemsByIds(projectId, ids)`, `ExpandProjectKnowledgeRelationsService`, 요청·응답 DTO, 컨트롤러 GET.
- 도는 방법: frontier 항목이 이 프로젝트에 다 있는지 먼저 보고(하나라도 없으면 404), 홉마다 질의 하나로
  `limit + 1` 행을 관계 ID 오름차순으로 읽는다. 이미 담은 관계는 버리고, 누적이 `limit` 을 넘으면 거기서
  자른 뒤 `truncated` 와 멈춘 홉을 싣고 끝낸다. 다음 frontier 는 새 관계의 끝점 중 아직 안 넓힌 것이고,
  비면 홉이 남아도 끝난다. 끝점 항목은 마지막에 모인 ID 로 한 번 읽는다
- 판정 순서는 **인자 → 판 → 존재**다. spec 의 표가 말하는 순서는 판과 존재 사이의 것이고,
  형식 검증은 Bean Validation 이라 어차피 조회에 들어오기 전에 돈다. 설정 상한만 판 뒤로 미루면
  같은 "인자가 틀렸다"가 어느 인자냐에 따라 400 이거나 409 가 된다. `requireWithinBudget` 과
  Bean Validation 이 400 을, `requireProject` 가 409 를, frontier 확인이 404 를 낸다
- 검증: `./gradlew test --tests 'ProjectKnowledgeControllerApiTest'` — `hops=2` 한 번이 `hops=1` 두 번과
  같은지, 상한 초과가 잘림과 멈춘 홉을 내는지, 없는 frontier 가 404 인지, 판이 다르면 409 인지
- 되돌리기: revert 로 경로가 사라진다. 앞 단계는 안 건드린다

### 6. 계약 생성과 docs 미러

- 바꾸는 것: `ProjectKnowledgeControllerDocsTest` 에 관계 경로의 성공과 409·404·400 을 더하고,
  `ExposedEnumContractTest` 에 `RelationDirection` 을 못박는다. 계약을 생성해 경로 하나만 늘었는지 보고
  docs 미러를 같은 흐름에서 옮긴다.
- 검증: `./gradlew clean openapi3` 뒤 `contracts/specs/openapi3-server.yml` 과 diff — 새 경로 하나
  외에 기존 경로의 응답 스키마가 그대로여야 한다. `clean` 을 빼지 않는다
- 되돌리기: 생성물이라 revert 대상이 아니다. 미러 커밋만 되돌리면 된다

## 마지막 관문

`./gradlew spotlessCheck build` 를 6단계까지 끝낸 뒤 한 번 통째로 돌린다. CI 가 PR 과 `dev` push 에서
같은 것을 돌지만(APP-532) APP → PRO 는 PR 없이 합치므로 **여기서 안 걸리면 PRO → `dev` PR 까지 아무
데서도 안 걸린다.**

그다음 실제 PostgreSQL 에 항목·관계를 만 개 규모로 넣고 frontier 20개·`hops=3` 요청의 실행 계획을
읽는다. 홉마다 `idx_approved_knowledge_relations_source`·`_target` 을 타야 하고, 프로젝트 전체 스캔이
보이면 실패다. 이 확인은 자동 테스트로 두지 않는다 — 실행 계획을 단언하는 테스트는 계획이 바뀔 때마다
깨지고 회귀는 못 잡는다.

## 안 하는 것

- 항목 하나의 판 이력 조회(`/knowledge/items/{itemId}/revisions`). AI 가 실제로 필요해질 때 낸다
- 잘림을 이어 읽는 커서. spec 이 두지 않기로 했다
- 프로젝트 간 연결·정제 제안의 저장·조회. 형제 [APP-569](https://linear.app/minswon/issue/APP-569)
- `openapi3-ai.yml` 의 `requestedByUserId` 반영. 그 계약의 원본은 heymoa-ai 이고 같은 이슈 번호로
  그쪽이 맞춘다
- web 사본의 `NOTE_APPROVED` 갱신. APP-570 이 남긴 것이고 web 담당이다
