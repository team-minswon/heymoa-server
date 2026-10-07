# 영속 분리 3 — 분석 요청 · 검토본 — 구현 기록

- 이슈: APP-983 (PRO-57-I40, 선행 I39 = APP-978). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I40-persistence-split-analysis.md`
- 규약은 APP-949·976·978 이 정한 그대로 따른다(`AuditableJpaEntity`·`XxxEntity`·`from`/`toDomain`/`reflect`·변경 감지 → 명시 `save`·`@QueryProjection` 은 persistence `Row`). 스키마·마이그레이션·API 변경 없음
- 이 묶음의 엔티티는 `rg -l '^@Entity([(]|$)' -g '**/com/heymoa/analysis/**'` 의 **여섯**(`MeetingAnalysisRequest`·`MeetingReview`·`MeetingReviewItemRecord`·`AnalysisJob`·`MeetingItem`·`MeetingItemEvidence`)이고 `@Embeddable` 은 `Assignee`·`ReviewCitation`·`ReviewDecision`·`ReviewOriginalProposalRef` 넷이다

## 변경 목록 (엔티티 대응표 — 전 `core` ↔ 후)

| 전 (`core` `analysis/domain`) | 후 도메인 모델 (`core`, JPA 모름) | 후 엔티티 (`persistence` `analysis/infra/persistence`) | 테이블 |
|---|---|---|---|
| `MeetingAnalysisRequest` | `MeetingAnalysisRequest` (`create`·`restore`, 콜백·거절·지각 판정 메서드 그대로) | `MeetingAnalysisRequestEntity` | `meeting_analysis_requests` |
| `MeetingReview` | `MeetingReview` (`create`·`restore`, `add`·`replace`·`approve`·`linkTask`·`requireVersion` 그대로) | `MeetingReviewEntity` (항목 컬렉션 cascade·고아 제거·`@OrderBy`·EAGER) | `meeting_reviews` |
| `MeetingReviewItemRecord` | `MeetingReviewItemRecord` (`of`·`restore`, `toItem`·`update`·`linkTask`·`end` 그대로) | `MeetingReviewItemEntity` (인용·선택 `@ElementCollection` EAGER SUBSELECT) | `meeting_review_items` · `meeting_review_item_citations` · `meeting_review_item_decisions` |
| `ReviewCitation` · `ReviewDecision` · `ReviewOriginalProposalRef` (`@Embeddable` 데이터 클래스) | 같은 이름의 평범한 데이터 클래스 | `ReviewCitationEmbeddable` · `ReviewDecisionEmbeddable` · `ReviewOriginalProposalRefEmbeddable` (`from`/`toDomain`) | (위 표의 열) |
| `AnalysisJob` | **없음** | `AnalysisJobEntity` | `analysis_jobs` |
| `MeetingItem` | **없음** | `MeetingItemEntity` | `meeting_items` |
| `MeetingItemEvidence` | **없음** | `MeetingItemEvidenceEntity` | `meeting_item_evidence` |
| `Assignee` (`@Embeddable`) | **예외 — 그대로 `core`** | (검토 항목 엔티티가 그대로 `@Embedded`) | `assignee_*` 열 |

- 엔티티는 `AuditableJpaEntity` 를 상속한다. 열 선언(`@Column` 길이·nullable·updatable·`columnDefinition`)은 원본 그대로 옮겨 `ddl-auto: validate` 를 통과한다. 검토본의 `@OneToMany(cascade = ALL, orphanRemoval = true, fetch = EAGER) @JoinColumn(name = "review_id", nullable = false, updatable = false) @OrderBy("itemId ASC")` 과 항목의 `@ElementCollection(EAGER) @Fetch(SUBSELECT)` 는 한 글자도 안 바꿨다
- 구형 분석 셋(`AnalysisJob`·`MeetingItem`·`MeetingItemEvidence`)은 **코드가 쓰는 곳이 없다**. 새로 만들지 않고 읽기 쿼리(`AnalysisJobQueryDaoImpl`)와 테스트 준비 코드만 만든다. 도메인 모델을 두면 죽은 코드라 (YAGNI) 엔티티만 `persistence` 로 옮겼다(`git mv`). 이름만 `…Entity` 가 됐고 `create`·`markSucceeded` 등은 그대로다
- `@QueryProjection`: `AnalysisJobRow`·`MeetingItemRow` 는 `AnalysisJobQueryDaoImpl` 안에서만 쓰여 `persistence` 로 `git mv` 했다(포트는 원래 `AnalysisResultView` 를 돌려줘서 투영 타입이 포트 밖에 샌 적이 없다). `KnowledgeNodeOrigin` 은 **안 옮겼다** — 포트(`ProjectKnowledgeQueryDao`) 반환 타입이고 프로젝트 지식 쿼리의 몫이라 I42 에서 한다
- JPQL/네이티브: `MeetingAnalysisRequestJpaRepository` 의 JPQL 엔티티 이름만 `MeetingAnalysisRequestEntity` 로 바뀌었다(네이티브 두 쿼리는 테이블 이름이라 그대로). `MeetingReviewJpaRepository` 의 `findByNoteIdForUpdate`(`PESSIMISTIC_WRITE`)는 그대로이고 엔티티 이름만 바뀌었다. 조건부 UPDATE `markExpired`(`@Modifying(clearAutomatically)`)·만료 후보 조회는 영속 모듈에 그대로 있다
- Q 타입: 다른 도메인의 Dao 셋이 `QMeetingReview`·`QMeetingReviewItemRecord`·`QReviewCitation` 을 쓰던 것을 `QMeetingReviewEntity`·`QMeetingReviewItemEntity`·`QReviewCitationEmbeddable` 로 바꿨다(`InternalAgentContextQueryDaoImpl`·`ProjectKnowledgeQueryDaoImpl`·`ProjectKnowledgeRepositoryImpl`·`MeetingApprovalResultQueryDaoImpl`, 그리고 `AnalysisJobQueryDaoImpl` 자신). 식별자 이름만 바뀌었고 쿼리 형태는 같다

## 검토본 자식 컬렉션이 저장 때 반영되는 방식 (완료 기준 2)

도메인 `MeetingReview` 는 항목을 평범한 `MutableList<MeetingReviewItemRecord>` 로 들고, 엔티티의 `reflect` 가 같은 삽입·삭제·순서를 만든다.

| 모델에서 | 저장 때 (`MeetingReviewEntity.reflect`) | 전과 같은 SQL |
|---|---|---|
| 항목 추가 (`add`) | 컬렉션 **끝에** `MeetingReviewItemEntity.from` 을 더한다 → cascade 삽입(항목·인용·선택) | 전에도 `records += …` 였다 |
| 항목 교체 (`replace`) | 같은 `itemId` 의 엔티티에 `reflect` — 인용·선택은 **다를 때만** `clear`+`addAll` | 전 `update()` 는 바뀔 때만 불렸고 항상 `clear`+`addAll` 이었다. 같으면 아무 행도 안 쓴다 |
| 항목 삭제 | 모델에서 빠진 엔티티를 컬렉션에서 뺀다 → 고아 제거로 항목·인용·선택 행 삭제 | 도메인에 삭제 메서드는 없다(전과 같음). 시험은 필드 리플렉션으로 뺀다 |
| 판 | `revision`·`approvalId` 를 옮긴다 (`@Version` 이 아니라 모델의 `requireVersion`) | 같음 |
| 읽을 때 | `@OrderBy("itemId ASC")` 로 정렬, 인용·선택은 모델이 `sortedWith`·`sortedBy` | 같음 |

검토 항목 행을 **두 곳이 쓴다** — 검토본 저장은 편집·할 일 연결 열을, 프로젝트 쪽 `ProjectKnowledgeRepository.saveNode` 는 **종료 열**(`endedAt`·`endedByApprovalId`)만 쓴다. 두 `reflect`(`reflect`·`reflectEnd`)가 겹치는 열이 없어 서로 덮지 않는다. 모델 `MeetingAnalysisRequest.expiredAt` 도 같은 원리다 — 만료 스윕의 조건부 UPDATE 만 쓰고 `reflect` 는 건드리지 않는다.

## 변경 감지 의존 지점 목록 (이 묶음) — 전부 명시 `save`

| 위치 | 전 | 후 |
|---|---|---|
| `AddMeetingReviewItemService` | `review.add` 만, 커밋 때 변경 감지 | `add` 뒤 `reviews.save(review)`. 응답 스냅샷은 반환값 (`MeetingReviewRepository` 새 의존) |
| `UpdateMeetingReviewItemService` | `review.replace` 만 | `replace` 뒤 `save`. 응답 스냅샷은 반환값. 같은 값이라 판이 안 오르면 `reflect` 가 아무것도 안 바꾼다 |
| `ReceiveMeetingAnalysisCallbackService` | `bindExecution`·`storeCallback`/`replaceCallback`·`recordLateCallback` 이 커밋 때 반영 | 최신 요청 조회(`findLatestByNoteIdRequesting`, 네이티브)와 흐름 알림(`changed`) **앞**에서 `requests.save(request)`. 본문이 늦게 온 콜백으로 일찍 `return` 하는 가지도 처음 묶인 실행 정보가 남아야 하므로 `return` 앞에 `save` |
| `RecordMeetingAnalysisRejectionHandler` | `request.reject` 만 (`REQUIRES_NEW` 라 커밋 때 반영) | 거절이 새로 적혔을 때 `lifecycle.rejected`·`changed`(흐름 알림이 거절을 읽는다) **앞**에서 `save` |
| `RecordMeetingApprovalHandler` | `review.approve` + 확정 블록 안 `review.linkTask` 가 변경 감지. 곧바로 `results.find`(쿼리 앞 자동 flush)가 읽었다 | `approve` 뒤, `results.find` **앞**에서 `reviews.save(review)` (`MeetingReviewRepository` 새 의존) |
| `ApproveMeetingReviewHandler` (노드 종료) | `node.end(...)` 가 변경 감지 | `node.end` 뒤 `knowledge.saveNode(node)` — 포트에 `saveNode` 신설. 검토본 저장과 열이 안 겹친다 |

**변경 감지가 아니라서 그대로인 곳.** `CaptureMeetingAnalysisRequestHandler`(새 요청 `save`)·`CreateMeetingReviewHandler`(새 검토본 `save`)는 원래 명시였다. `RecordExpiredAnalysisRequestsHandler` 는 조건부 UPDATE(`markExpired`)라 모델을 거치지 않는다. 읽기만 하는 곳(`ReadMeetingAnalysisFlowHandler`·`MeetingReviewSuggestionHandler`·`GetMeetingReviewSummaryService`·`GetInternalNoteContextService` 등)은 변경 감지에 기대지 않는다. 동기 이벤트 리스너가 읽는 값(요청·검토본)을 바꾼 뒤 이벤트를 발행하는 자리는 위 표에 전부 있다 — 발행 앞에서 저장한다.

모델은 영속 컨텍스트에 안 붙어 있으므로 **`save` 를 빼면 조용히 반영되지 않는다.** 위 목록이 이 묶음의 전부이고, 통합 테스트(`ReceiveMeetingAnalysisCallbackServiceIT`·`MeetingReviewIT`·`ApproveMeetingReviewServiceIT`·`MeetingApprovalStorageIT`·`MeetingReviewPersistenceBehaviorIT`·`ReplacementTargetHandlerIT`)가 반영 여부를 본다.

## `save` 반환값을 쓰는 지점

- `AddMeetingReviewItemService`·`UpdateMeetingReviewItemService`: 반환값으로 `MeetingReviewSnapshot` 을 만든다
- `CreateMeetingReviewHandler`: 새 검토본의 반환값에서 `id`·`revision` 을 쓴다(기존 그대로)
- `Fixtures.meetingAnalysis`: `save` 의 반환값을 돌려준다(전에는 `saveAndFlush` 의 반환값이었다). 호출한 쪽은 `request.id`·`createdAt` 만 읽는다
- `MeetingAnalysisRequestRepositoryImpl.save`: id 는 부르는 쪽이 정하므로 「저장된 행을 읽어 반영, 없으면 새 행」으로 분기한다. 새 행의 `merge` 가 돌려준 인스턴스에서 감사 시각을 읽는다(전의 `jpa.save` 와 같은 경로)
- `CaptureMeetingAnalysisRequestHandler`·`ApproveMeetingReviewHandler`·`RecordMeetingApprovalHandler` 등은 반환값을 버린다(id 가 이미 있는 갱신)
- **저장 뒤 그 인스턴스를 읽던 테스트 준비 코드**: `Fixtures.meetingAnalysis` 한 곳(위). 그 밖에 넘긴 인스턴스의 감사 시각·id 를 저장 뒤에 읽던 곳은 없다

## 테스트 준비 코드 변경 (단언 변경 0)

- `Fixtures` 에 `endNode(projectId, itemId, at, approvalId)` 를 더했다. 전에는 테스트가 `findNode(...).end(...)` 만 부르고 변경 감지에 기댔다. 6곳(`ProjectKnowledgeControllerApiTest` 3·`ApproveMeetingReviewServiceIT`·`GetProjectKnowledgeChangesServiceIT`·`ReplacementTargetHandlerIT`)이 이것을 부른다. `Fixtures` 는 요청을 `MeetingAnalysisRequestJpaRepository` 대신 포트 `MeetingAnalysisRequestRepository` 로 저장한다
- 구형 분석 엔티티를 쓰던 테스트 5개 파일은 타입과 import 만 `…Entity` 로 바뀌었다: `GetInternalNoteContextServiceIT`·`GetInternalWorkspaceNotesServiceIT`·`GetLatestAnalysisServiceIT`·`AnalysisJobQueryDaoIT`·`NoteDeleteCascadeIT`
- `MeetingReviewPersistenceBehaviorIT`: `save` 없이 변경 감지에 기대던 세 시험(항목 더하기·고아 제거·고치기)에 `reviews.save` 를 더했다. 제목을 바꾼 것은 하나다 — `읽어 온 검토본에 항목을 더하면 save 없이 …` → `읽어 온 검토본에 항목을 더하고 저장하면 …`(전제가 달라졌다. 단언은 그대로). 나머지 두 시험의 이름은 그대로이고 단언도 그대로다
- 새 시험: `MeetingReviewPersistenceBehaviorIT` 1건(**항목을 한 번에 더하고 고치고 빼서 저장하면 저장된 검토본과 자식 행이 모델과 같다** — 완료 기준 2), `MeetingAnalysisRequestRepositoryImplIT` 3건(저장하면 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다 / 바꾼 요청은 저장해야 반영된다 / 저장은 만료 스윕이 적은 만료 시각을 덮지 않는다)
- 단위 시험 `ReadMeetingAnalysisFlowHandlerTest` 는 안 고쳤다 — 저장 전 요청의 `createdAt` 이 `Instant.EPOCH` 라는 전제(감사 기반 클래스의 기본값)를 이 모델이 이어받았다. 그래서 요청 모델의 시각은 `Instant?` 가 아니라 `Instant` 이고, 전과 같은 값이다
- `CoreEntityOpenTest` 는 손대지 않았다(`core` 의 엔티티 목록은 `AuditableEntity`·`WorkspaceMember` 만 단언한다)

## 증거

| 기준 | 결과 |
|---|---|
| I48 의 검토본 동작 테스트가 단언을 바꾸지 않고 통과 | `MeetingReviewPersistenceBehaviorIT` 기존 10건 통과(위: 준비 코드의 `save` 와 제목 하나만 바뀜) |
| 항목 추가·삭제·교체 뒤 저장된 검토본과 자식 행을 조회해 이전과 같다는 통합 테스트 | 위 새 시험 |
| 공용 계층에 이 묶음의 JPA 매핑 선언이 없다 | `rg -l '^@(Entity\|Embeddable\|Converter\|MappedSuperclass)' core/src/main/kotlin/com/heymoa/analysis` 결과 **`Assignee.kt` 하나**(예외, 아래) |
| 영속 모듈에 같은 엔티티의 매핑이 있고 일대일로 대응 | 위 대응표 |
| 컨텍스트 기동·JPQL 검증 | 전체 `clean spotlessCheck build` 통과(4분 12초) |
| 마이그레이션 변경 | 0개 |
| 계약 해시 | `contract.sh` 로 기준(`base-contract.sha256`)과 맞댐: **차이 없음** (`openapi3.yml 2f7b0792…`, `asyncapi.yml 56b8892c…`) |
| 리스너 처리 시점 | 시작 커밋(`410627e95`)의 `git archive` 와 작업 트리에서 `listeners.sh gen` 을 만들어 맞댐: **차이 없음**(66줄) |
| 인벤토리 | 이 이슈가 더한 것은 `MeetingReviewItemJpaRepository` 빈·fragments·named-queries 3줄뿐이다. 나머지 차이 5줄은 앞선 영속 분리(APP-976·978·954)가 더한 테스트 지원 빈(`noteStore`·`transcript*Store`)이고 `rest`·`scheduled`·`event-listeners` 등은 같다 |
| 테스트 목록 | 기준 `base-tests.txt` 3024건 대비 **감소 0**. 늘어난 것 13건 중 이 이슈의 새 시험 4건, 앞선 이슈들이 이미 알린 늘어난 것 9건(`EndMeetingServiceIT` 1·`NoteRepositoryIT` 3·`NotificationRepositoryImplIT` 2·`TranscriptGapRecorderTest` 1·`TranscriptionSessionRepositoryIT` 2). 이름이 바뀐 것 3건: 이 이슈 1(`MeetingReviewPersistenceBehaviorIT`) + 앞선 이슈 2(`TranscriptionPersistenceBehaviorIT`). 전체 3037건, 실패 0 |

## 허용 목록 변화

- `src/test/resources/boundary/entity-declarations.txt`: 7줄 삭제(`analysis/domain/AnalysisJob`·`MeetingAnalysisRequest`·`MeetingItem`·`MeetingItemEvidence`·`MeetingReview`·`MeetingReviewItem`·`MeetingReviewItemRecord`), 추가 0. `Assignee.kt` 는 남긴다
- `MeetingReviewItem.kt` 줄도 지웠다: 파일의 `@Embeddable` 셋을 벗겨 더는 선언이 없다
- `backward-imports.txt`·`common-ownership.txt`·`core-infra-imports.txt`·`presentation-infra-imports.txt`: 변화 없음

## 설계와 달라진 것

- **`Assignee` 의 `@Embeddable` 이 `core` 에 남는다 (완료 기준 3의 예외).** `ProjectTask`·`ProjectTaskRevision` 이 `@Embedded` 로 같은 값 타입을 쓰는데 이 둘은 I42(프로젝트) 몫이다. 분석 쪽만 `persistence` 로 옮기면 I42 가 풀 때까지 core 의 할 일 엔티티 매핑이 깨진다. **I46 의 해소 목록에 올릴 것:** `analysis/domain/Assignee.kt` — I42 가 할 일을 가르면 `AssigneeEmbeddable` 로 옮기고 `ReviewCitationEmbeddable` 과 같은 모양을 쓰면 된다
- 구형 분석 셋은 이슈 문구(도메인 모델과 엔티티를 가른다)와 달리 **도메인 모델을 만들지 않았다.** 쓰는 곳이 없어 모델이 죽은 코드가 된다. 위 대응표에 「없음」으로 적었다
- `MeetingAnalysisRequest` 의 저장 전 감사 시각은 다른 묶음의 `Instant?` 가 아니라 `Instant.EPOCH` 다(위)
- 이슈가 말한 「수제 버전 확인(`revision` 증가, `requireVersion`)은 영속 모듈에 둔다」: `requireVersion`·증가는 규칙이라 **도메인 모델에 남기고**(`@Version` 이 아니라 수제 확인), 영속 모듈은 `revision` 열을 옮기는 일만 한다. 판 충돌은 `MeetingReviewConflictException` 을 던지는 모델의 몫이고 그 시험은 그대로 통과한다

## 남은 위험 · 충돌 가능 파일

- **`save` 누락은 컴파일이 못 잡는다.** 위 목록이 이 묶음의 전부다. 새로 요청·검토본을 바꾸는 서비스를 더하는 쪽은 **바꾼 뒤 `save`, 동기 리스너·후속 쿼리가 읽으면 그 앞**을 지켜야 한다
- 같은 행의 모델을 한 트랜잭션에서 둘 들고 둘 다 저장하면 나중 `save` 가 앞의 변경을 되돌린다(스냅샷). 지금 호출 흐름에는 없다(검토본은 잠근 한 인스턴스를 확정 핸들러 사슬에 넘긴다). `ApproveMeetingReviewHandler` 의 `basis.review` 는 읽기 전용 스냅샷이다
- 검토본 `save` 는 종료 열을 쓰지 않는다. 확정된 검토본의 노드를 끝내는 경로(`saveNode`)만 종료 열을 쓴다 — 나중에 검토본이 확정 뒤에도 항목을 바꾸는 경로가 생기면 이 분리를 다시 본다
- `ReceiveMeetingAnalysisCallbackService` 는 `save` 를 두 번 부를 수 있다(일찍 `return` 하는 가지 한 번, 아니면 흐름 알림 앞 한 번 — 한 호출에서 둘 다 부르지는 않는다)
- **충돌 가능 파일** (APP-985 I41 제안·관계·이벤트, APP-997 I43 워크스페이스·사용자와):
  - `harness/rules/architecture.md`: 「엔티티는 스스로를 지킵니다」 첫 문장(가른 애그리거트 목록)과 규약 뒤에 새 단락(`자식 컬렉션이 있는 애그리거트`). 첫 문장은 같은 줄이라 합치기만 하면 된다
  - `src/test/resources/boundary/entity-declarations.txt`: 서로 다른 줄을 지운 충돌은 둘 다 지운 것이 정답이다
  - `persistence/src/testFixtures/.../Fixtures.kt`: import 두 줄(`MeetingAnalysisRequestJpaRepository` 삭제·`MeetingAnalysisRequestRepository` 추가), 생성자 인자 한 줄, `meetingAnalysis` 반환 한 줄, `endNode` 함수
  - `persistence/.../ProjectKnowledgeQueryDaoImpl.kt`·`ProjectKnowledgeRepositoryImpl.kt`·`MeetingApprovalResultQueryDaoImpl.kt`·`InternalAgentContextQueryDaoImpl.kt`: 분석 Q 타입 import 줄. I42 가 같은 파일에서 프로젝트 Q 타입 import 를 바꾸면 import 블록에서 충돌한다 — 양쪽을 둘 다 살리면 된다
  - `core/.../ProjectKnowledgeRepository.kt`·`RecordMeetingApprovalHandler.kt`·`ApproveMeetingReviewHandler.kt`: I42 가 프로젝트 확정 쪽을 가르면 겹친다
