# 영속 분리 5 — 프로젝트 지식 · 할 일 · 개념 요약 — 구현 기록

- 이슈: APP-991 (PRO-57-I42, 선행 I40 = APP-983, I41 = APP-985). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I42-persistence-split-project.md`
- 규약은 APP-949·976·978·983·985·997·999·948 이 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence `Row`). 스키마·마이그레이션·API 변경 없음
- 이 묶음의 엔티티는 `rg -l '^@Entity([(]|$)' -g '**/com/heymoa/project/**'` 의 **아홉**이고 `@Embeddable` 은 `KnowledgeEndpoint`·`KnowledgeReference`(shared)·`Assignee`(analysis) 셋이다. 이 이슈가 `core` 의 마지막 JPA 엔티티를 가른다

## 변경 목록 (엔티티 대응표 — 전 `core` ↔ 후)

| 전 (`core` `project/domain`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence` `project/infra/persistence`) | 테이블 |
|---|---|---|---|
| `Project` | `Project` (`create`·`restore`, `update`·`advanceApproval` 그대로) | `ProjectEntity` | `projects` |
| `ProjectTask` | `ProjectTask` (`create`·`restore`, `revise`·`values` 그대로) | `ProjectTaskEntity` | `project_tasks` |
| `ProjectTaskRevision` | `ProjectTaskRevision` (`byApproval`·`byMember`·`restore`) | `ProjectTaskRevisionEntity` | `project_task_revisions` |
| `KnowledgeRelation` | `KnowledgeRelation` (`create`·`restore`, `end` 그대로) | `KnowledgeRelationEntity` (근거 `@ElementCollection` EAGER SUBSELECT) | `knowledge_relations` · `knowledge_relation_evidence` |
| `MeetingApproval` | `MeetingApproval` (`create`·`restore`, `requireSameRequest`) | `MeetingApprovalEntity` | `meeting_approvals` |
| `ProjectAnalysisRequest` | `ProjectAnalysisRequest` (`create`·`restore`, 콜백·지각 판정 그대로) | `ProjectAnalysisRequestEntity` | `project_analysis_requests` |
| `ProjectConceptSummary` | `ProjectConceptSummary` (`create`·`restore`, `begin`·`succeed`·`fail`·`unavailable`·`finish`) | `ProjectConceptSummaryEntity` | `project_concept_summaries` |
| `ProjectSummaryStatement` | **없음** — `ProjectSummaryContent.Statement` 값이 이미 있다 | `ProjectSummaryStatementEntity` (소스 cascade·고아 제거·`@OrderBy("id ASC")`) | `project_summary_statements` |
| `ProjectSummaryStatementSource` | **없음** — `ProjectSummaryContent.Source` | `ProjectSummaryStatementSourceEntity` (근거 `@ElementCollection`) | `project_summary_statement_sources` · `…_source_evidence` |
| `KnowledgeEndpoint` (`@Embeddable`) | 평범한 `data class` | `KnowledgeEndpointEmbeddable` (`from`/`toDomain`, 열 이름은 관계 엔티티의 `@AttributeOverrides`) | `source_*` · `target_*` 열 |
| `KnowledgeReference` (`shared`, `@Embeddable`) | 평범한 `data class` | `KnowledgeReferenceEmbeddable` | `item_id` · `item_revision` 열(소스 엔티티가 덮어씀) |
| `Assignee` (`analysis`, `@Embeddable`) | 평범한 `data class` | `AssigneeEmbeddable` (`persistence` `analysis/infra/persistence`) | `assignee_*` 열 |

- 엔티티는 `AuditableJpaEntity` 를 상속한다. 열 선언(`@Column` 길이·nullable·updatable·`columnDefinition`)은 원본 그대로 옮겨 `ddl-auto: validate` 를 통과한다
- 요약 진술·소스는 읽기가 Dao(`ProjectConceptSummaryQueryDaoImpl`)뿐이고 쓰기 입력이 `ProjectSummaryContent.Statement` 값이라 도메인 모델을 또 만들지 않았다(YAGNI). 포트 `ProjectSummaryStatementRepository.saveAll` 은 `(requestId, List<Statement>)` 를 받아 엔티티가 만든다. 요약 진술의 자식 컬렉션(`cascade ALL`·`orphanRemoval`·`@OrderBy("id ASC")`)은 한 글자도 안 바꿔 엔티티에 남았다 — I40 의 검토본처럼 컬렉션 매핑을 영속 모듈이 지킨다(진술은 넣기만 하므로 `reflect` 가 없다)
- 감사 시각: `Project`·`ProjectAnalysisRequest`·`MeetingApproval`·`ProjectTaskRevision` 은 저장 전 `Instant.EPOCH`(분석 요청의 `createdAt` 으로 만료를 계산하고, `ProjectResult`·`ProjectTaskRevisionResult`·`ReplacementTargetHandlerIT` 가 읽는다). `ProjectTask`·`KnowledgeRelation`·`ProjectConceptSummary` 는 읽는 곳이 없어 싣지 않았다
- `@QueryProjection`: `ProjectProjection`(포트) → 일반 DTO + `persistence` 의 `ProjectRow`. `KnowledgeNodeOrigin`(포트 `ProjectKnowledgeQueryDao.nodeOrigins` 반환) → 일반 DTO + `KnowledgeNodeOriginRow`(**(b) 처리**). `KnowledgeNodeRow`·`ProjectTaskRow`·`KnowledgeRelationRow`·`KnowledgeEvidenceRow` 는 `ProjectKnowledgeQueryDaoImpl` 안에서만 쓰여 `git mv` 로 `persistence` 로 옮겼다(`ProjectTaskRow` 의 담당은 `AssigneeEmbeddable?`, Dao 가 `toDomain()` 으로 푼다)
- JPQL: `ProjectJpaRepository.findByIdAndWorkspaceIdForUpdate`(`PESSIMISTIC_WRITE`)와 `ProjectAnalysisRequestJpaRepository` 의 네 쿼리가 엔티티 이름만 `…Entity` 로 바뀌었다. 조건부 UPDATE `markExpired`(`@Modifying(clearAutomatically)`)·만료 후보 조회·네이티브 `matchesCallback` 은 영속 모듈에 그대로다
- Q 타입: 프로젝트를 조인하던 `NoteQueryDaoImpl`·`ScopeQueryDaoImpl`·`InternalAgentContextQueryDaoImpl` 의 `QProject` import 줄만 `QProjectEntity` 별칭으로 바꿨다. 식별자(`project`)는 별칭으로 그대로다

## (a)~(e) 처리 결과

| 항목 | 결과 |
|---|---|
| (a) `Assignee` | `core` 의 `Assignee` 는 일반 `data class` 가 됐고(검증 `init`·`person`·팩토리 그대로), 열 매핑은 `AssigneeEmbeddable` 이 갖는다. 쓰는 엔티티 셋(`MeetingReviewItemEntity`·`ProjectTaskEntity`·`ProjectTaskRevisionEntity`)이 모두 `@Embedded AssigneeEmbeddable?` 이다. 열 이름·길이는 원본과 같다 |
| (b) `KnowledgeNodeOrigin` | 위. `Row.toProjection()` 으로 포트에 나간다 |
| (c) `saveNode` 와 프로젝트 지식 모델 저장 | **서로 덮지 않는다.** `saveNode` 는 `meeting_review_items` 의 종료 열 둘(`ended_at`·`ended_by_approval_id`)만 쓰고(`reflectEnd`), 이 이슈의 모델 저장은 `project_tasks`·`project_task_revisions`·`knowledge_relations`·`meeting_approvals`·`projects`·분석 요청·요약 표만 쓴다. 표가 다르고 겹치는 열이 없다. 새 시험 `ProjectKnowledgeRepositoryImplIT` 이 같은 흐름에서 `saveTask` 와 `saveNode` 를 둘 다 부른 뒤 두 쪽 값이 모두 남는지 본다. (참고: `saveNode` 는 읽은 엔티티에 옮기는 것이라 서비스처럼 트랜잭션 안에서 불러야 한다. 시험도 그렇게 부른다) |
| (d) `CoreEntityOpenTest` | `core` 의 JPA 클래스가 `AuditableEntity`(`@MappedSuperclass`) 하나만 남아 단언을 `contains("AuditableEntity")` 로 맞췄다 |
| (e) `core` 에 남은 JPA 선언 | 아래 전수 확인. I46 입력 |

### (e) 전수 확인 — I46 입력

```
$ rg -l '^@(Entity|Embeddable|Converter|MappedSuperclass)' core/src/main/kotlin
core/src/main/kotlin/com/heymoa/common/infra/persistence/AuditableEntity.kt
```

- 남은 것은 **`AuditableEntity` 하나**다(`@MappedSuperclass`). 쓰는 엔티티는 더 없다. I46 이 이 클래스 파일을 지우고, `entity-declarations.txt` 의 마지막 줄·`CoreEntityOpenTest` 의 `contains("AuditableEntity")`(클래스가 없어지면 그 시험 전체)·`ModuleBoundaryRuleTest` 의 합성 예(`MSrc … AuditableEntity` 두 곳은 합성 소스라 클래스 존재와 무관)·`common-ownership.txt` 의 `infra/persistence/AuditableEntity.kt` 줄·`core` 의 KSP/Querydsl 설정과 JPA 임시 허용(core 의존)을 정리하면 된다
- `@Converter`·`@Embeddable` 은 `core` 에 하나도 없다(`TurnFailureCodeConverter` 등은 이미 영속 모듈)
- `core-infra-imports.txt` 의 `AuditableEntity APP-950` 줄은 import 하는 엔티티가 없어져 이 이슈에서 지웠다

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

| 위치 | 전 | 후 |
|---|---|---|
| `UpdateProjectService` | `project.update` 만, 커밋 때 변경 감지 | `update` 뒤 `projectRepository.save(project)`, **`ProjectKnowledgeChangedEvent` 발행 앞**. 응답은 `save` 반환값(`ProjectResult.from(saved)`) |
| `CreateProjectTaskService` | `project.advanceApproval()` 만 | `advanceApproval` 뒤 `projects.save(project)` (할 일 판 저장·이벤트 발행 앞) |
| `UpdateProjectTaskService` | `task.revise`·`project.advanceApproval` 이 변경 감지 | 바뀐 경우에만 `knowledge.saveTask(task)`, `advanceApproval` 뒤 `projects.save(project)`, 그 뒤 `saveTaskRevision`·이벤트. 값이 같으면(`changed == false`) 아무것도 저장하지 않는다(전과 같음). 담당 검사 실패는 저장 앞이라 아무것도 안 남는다 |
| `RecordMeetingApprovalHandler` | `project.advanceApproval()` 이 변경 감지, 곧바로 확정 기록 insert·`results.find`(쿼리 앞 자동 flush) | `advanceApproval` 뒤 `projects.save(project)` (`ProjectRepository` 새 의존). `results.find` 앞이고 확정 기록 저장 앞이다 |
| `ApplyLateMeetingRelationsHandler` | `existing.forEach { it.end(now) }`·`project.advanceApproval()` 이 변경 감지 | 닫은 관계마다 `knowledge.saveRelation(it)`, `advanceApproval` 뒤 `projects.save(project)`, 둘 다 `ProjectKnowledgeChangedEvent` 발행 앞 |
| `ReceiveProjectSummaryCallbackService` | `bindExecution`·`recordLateCallback`·`storeCallback`·`summary.finish` 가 변경 감지 | `storeCallback` 뒤 `requests.save(request)`, `finish` 뒤 `summaries.save(summary)`. 요약 진술 `saveAll` 은 새 행이라 원래 명시 |
| `CaptureProjectSummaryRequestHandler` | 요청·요약 모두 원래 명시 `save` | 그대로 |

**변경 감지가 아니라서 그대로인 곳.** `CreateProjectService`(새 프로젝트 `save`)·`ApproveMeetingReviewHandler`(새 할 일 `saveTask`·판·관계 `save`; 노드 종료는 APP-983 의 `saveNode`)·`RecordExpiredProjectAnalysisRequestsHandler`(조건부 UPDATE `markExpired`)·`RequestProjectSummaryHandler`·읽기만 하는 Dao·`GetProject*Service`·`DeleteProjectService`(`delete` 가 id 로 엔티티를 찾아 지운다). 동기 이벤트 리스너·후속 쿼리가 읽는 값(프로젝트 설명 판·승인 판, 확정 기록)을 바꾼 뒤 이벤트를 발행하는 자리는 위 표에 전부 있고 모두 발행 앞에서 저장한다.

모델은 영속 컨텍스트에 안 붙어 있으므로 **`save` 를 빼면 조용히 반영되지 않는다.** 위 목록이 이 묶음의 전부다.

## `save` 반환값을 쓰는 지점

- `UpdateProjectService`: 반환값으로 `ProjectResult` 를 만든다 (`updatedAt` 은 전과 같이 저장 때 갱신 전 값 — 이 시험이 보는 바가 없다)
- `CreateProjectService`: 반환값에서 id·감사 시각을 읽는다 (기존 그대로)
- `CreateProjectTaskService`·`ApproveMeetingReviewHandler.promote`: `saveTask` 반환값의 `id`·`revision` 을 판·관계·검토본 연결(`review.linkTask`)에 쓴다. 넘긴 `ProjectTask` 에는 id 가 없다
- `RecordMeetingApprovalHandler`: `approvals.save(...)` 반환값의 `id`·`createdAt`(`createdAt` 은 `Fixtures.meetingApproval` 을 통해 `ReplacementTargetHandlerIT` 가 읽는다)
- `ProjectAnalysisRequestRepositoryImpl.save`·`ProjectConceptSummaryRepositoryImpl.save`: id 를 부르는 쪽이 정하므로 「저장된 행을 읽어 반영, 없으면 새 행」으로 분기한다. 요청의 `reflect` 는 만료 시각을 안 쓴다
- **저장 뒤 그 인스턴스를 읽던 테스트 준비 코드**: `Fixtures.project`·`description`·`meetingApproval`(반환값을 돌려준다), 새 `ProjectStore`
- **Spring Data 저장소를 직접 부르던 테스트 준비 코드**: `Fixtures`·`ProjectQueryDaoIT`·`ProjectRepositoryIT`·`ProjectControllerApiTest` 의 `ProjectJpaRepository` → `ProjectStore`(testFixtures, 포트 위). `ApproveMeetingReviewServiceIT`·`MeetingApprovalStorageIT`·`ApproveMeetingReviewControllerApiTest` 는 엔티티의 열을 읽거나 개수만 세므로 저장소를 그대로 둔다(엔티티 타입이 바뀌어도 프로퍼티 이름이 같다)

## 테스트 준비 코드 변경 (단언 변경 0)

- `Fixtures` 에 `advanceApproval(projectId, workspaceId)`(프로젝트 행을 잠근 뒤 올리고 저장)를 더했다. 전에는 테스트가 `findByIdAndWorkspaceIdForUpdate(...).advanceApproval()` 만 부르고 변경 감지에 기댔다. 5곳(`ProjectKnowledgeControllerApiTest` 4·`ReceiveProjectSummaryCallbackServiceIT`·`ReadProjectKnowledgeServiceIT` 2·`MeetingApprovalStorageIT`)이 이것을 부른다. `Fixtures` 는 `ProjectJpaRepository` → `ProjectStore`, `MeetingApprovalJpaRepository` → 포트 `MeetingApprovalRepository`
- `ProjectKnowledgeControllerApiTest`: `save` 없이 변경 감지에 기대던 곳(`bindExecution`·`project.update`·`begin`·`succeed`/`fail`·`unavailable`·`task.revise`)에 `save` 를 더했고 요약 진술 준비가 `ProjectSummaryStatement.of(first, …)` → `statements.saveAll(first, listOf(…Statement))` 로 바뀌었다(값은 같다)
- 단위: `UpdateProjectServiceTest`·`UpdateProjectTaskServiceTest` 의 준비에 `save`·`saveTask` 목을 더했다(`answers { firstArg() }`). 단언은 그대로다
- `CoreEntityOpenTest`: 위 (d)
- 새 시험(새 Spring 컨텍스트 없음): `ProjectRepositoryIT` 2건(저장하면 id·감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다 / 바꾼 프로젝트는 저장해야 설명 판과 승인 판이 반영된다), `ProjectAnalysisRequestRepositoryImplIT` 3건(저장 반환 / 바꾼 요청은 저장해야 반영 / 저장은 만료 스윕이 적은 만료 시각을 덮지 않는다), `ProjectKnowledgeRepositoryImplIT` 3건(고친 할 일은 저장해야 반영 / 닫은 관계는 저장해야 반영 / 노드 종료와 할 일 저장은 서로를 덮지 않는다)

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: 12줄 삭제(`analysis/domain/Assignee`·`project/domain/*` 열 파일·`shared/domain/KnowledgeReference`), 추가 0. 남은 줄은 `AuditableEntity.kt` 하나(I46)
- `src/test/resources/boundary/core-infra-imports.txt`: 1줄 삭제(`AuditableEntity APP-950`), 추가 0
- `backward-imports.txt`·`common-ownership.txt`·`presentation-infra-imports.txt`: 변화 없음

## 규칙 문서

- `harness/rules/architecture.md`: 「엔티티는 스스로를 지킵니다」 첫 문장(전 애그리거트가 갈렸다)·`AuditableEntity` 줄·`@QueryProjection` 줄·`Assignee` 문장·Q 타입 문단을 맞췄고, 프로젝트 애그리거트 문단(바뀌는 모델·열, 값이 이미 있으면 모델을 또 만들지 않는다, EAGER 근거)을 더했다. `AuditableJpaEntity` KDoc 의 「아직 분리되지 않은 엔티티」 문장도 고쳤다

## 설계와 달라진 것

- 요약 진술·소스에는 도메인 모델을 만들지 않았다(위). 이슈 문구는 「요약 진술의 자식 컬렉션을 I40 의 검토본과 같은 방식으로」였는데, 검토본은 모델이 항목을 들고 `reflect` 가 삽입·삭제를 만들지만 진술은 넣기만 하고 읽기는 Dao 라 `reflect` 가 없다. cascade·고아 제거·정렬은 그대로 영속 모듈에 있다
- `KnowledgeRelationEntity` 의 근거 컬렉션을 `EAGER` + `SUBSELECT` 로 했다. 모델이 근거를 들고 있어 트랜잭션 밖(시험)에서도 모델로 옮길 수 있어야 한다. 관계를 엔티티로 읽는 곳은 `findOpenLedgerRelations`·`saveRelation` 뿐이고 Dao 는 투영만 읽어 SQL 이 늘지 않는다 (원장 관계에는 근거가 없어 컬렉션 select 가 빈 결과로 한 번 더 나간다)
- `ProjectTask`·`KnowledgeRelation` 에 감사 시각을 싣지 않았다(읽는 곳이 없다)

## 증거

| 기준 | 결과 |
|---|---|
| 확정 동작 인수 테스트가 단언을 바꾸지 않고 기준선과 같다 | 기존 시험의 단언 변경 0. 준비 코드만 바뀜(위). 인수·API·IT 전부 통과 |
| 공용 계층에 project 의 JPA 매핑 선언이 없다 | `rg -l '^@(Entity\|Embeddable\|Converter\|MappedSuperclass)' core/src/main/kotlin/com/heymoa/project` 결과 비어 있음. `Assignee`·`KnowledgeReference`(project 밖 파일)도 비어 있음. 영속 모듈에 일대일 대응(위 대응표). 예외 없음 |
| 컨텍스트 기동·JPQL 검증 | `rm -rf build/kspCaches */build/kspCaches` 뒤 전체 `clean spotlessCheck build` 통과(3분 23초) |
| 마이그레이션 변경 | 0개 |
| 계약 해시 | `contract.sh build` 후 `base-contract.sha256` 와 맞댐: **차이 없음** (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`), 종료 코드 0 |
| 리스너 처리 시점 | `listeners.sh gen` 결과를 `base-listeners.txt` 와 `diff`: **차이 없음**(66줄) |
| 인벤토리 | `base-inventory.txt` 와 맞댐: 빠진 것 0. 늘어난 것은 테스트 지원 빈과 `MeetingReviewItemJpaRepository` 빈·fragments·named-queries 3줄(앞선 이슈 몫)이고 이 이슈는 `projectStore` 한 개다. `rest`·`scheduled`·`event-listeners` 등은 같다. `beans (1276)` → `(1295)` |
| 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 **감소 0**. 전체 3072건, 실패 0. 이 이슈의 새 시험 8건(위). 기준에서 사라진 3줄은 모두 앞선 이슈의 개명이다(`MeetingReviewPersistenceBehaviorIT` 1·`TranscriptionPersistenceBehaviorIT` 2) — 이 이슈가 지우거나 바꾼 이름은 없다. 나머지 늘어난 것은 앞선 영속 분리 이슈들의 새 시험이다 |

## 남은 위험 · 충돌 가능 파일

- **`save` 누락은 컴파일이 못 잡는다.** 위 목록이 이 묶음의 전부다. 새로 프로젝트·할 일·관계·요청·요약을 바꾸는 서비스를 더하는 쪽은 **바꾼 뒤 `save`, 동기 리스너·후속 쿼리가 읽으면 그 앞**을 지켜야 한다
- 같은 행의 모델을 한 트랜잭션에서 둘 들고 둘 다 저장하면 나중 `save` 가 앞의 변경을 되돌린다(스냅샷). 지금 호출 흐름에는 없다 — 프로젝트는 잠근 한 인스턴스를 확정 사슬(`ReadMeetingApprovalBasisHandler` → `ApproveMeetingReviewHandler` → `RecordMeetingApprovalHandler`)에 넘긴다. `ReceiveProjectSummaryCallbackService` 는 요청을 `findByIdForUpdate` 로 한 번만 읽는다
- `saveNode` 는 읽은 엔티티에 옮기는 것이라 트랜잭션 안에서만 의미가 있다(APP-983 에서 그랬다). 프로덕션 호출(`ApproveMeetingReviewHandler`)은 늘 트랜잭션 안이다
- 분석 요청의 `save` 는 만료 시각을 쓰지 않는다. 만료 스윕이 `markExpired` 로 적은 값을 모델(`expiredAt` 읽기 전용)이 덮지 않는다 — 나중에 모델이 만료를 바꾸는 경로가 생기면 이 분리를 다시 본다
- 충돌 가능 파일: 이 이슈가 마지막 영속 분리라 병렬 형제가 없다. 프로젝트 브랜치에 새로 들어오는 변경이 건드릴 수 있는 곳은 `harness/rules/architecture.md`(위 문단)·`entity-declarations.txt`·`persistence/…/Fixtures.kt`(import·생성자 인자)·`ProjectKnowledgeQueryDaoImpl.kt`(Q 별칭 import 블록)
