# 회의록 항목 변경분 경로 → 승인 사건 → 채우기 마이그레이션, 세 커밋

- 이슈: [APP-1459](https://linear.app/minswon/issue/APP-1459) — 부모 [APP-1368](https://linear.app/minswon/issue/APP-1368)
- spec: docs `origin/main:projects/PRO-68-에이전트-검색과-할-일-데스크톱-CLI/spec/APP-1459/spec.md` @ `de9fd25`
- 코드 기준: heymoa-server `pro-68/에이전트-검색과-할-일-데스크톱-CLI` @ `07cf529a`
- 프로젝트 브랜치: `pro-68/에이전트-검색과-할-일-데스크톱-CLI` ← `dev`
- APP 브랜치: `feature/app-1459-meeting-record-changes` ← `pro-68/에이전트-검색과-할-일-데스크톱-CLI`
- 병합: APP → `pro-68` squash(`--subject "[APP-1459] … (#N)"`), `pro-68` → `dev` rebase merge
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 새 내부 경로 하나와 새 큐 사건 하나를 더할 뿐이고 기존 경로·사건의 모양은 그대로다. `openapi3-server.yml` 은 DocsTest 로 경로가 하나 는다. web 사본은 `/internal/**` 를 빼므로 web 계약은 그대로다(docs `contracts/README.md` §3). 큐 사건은 기계 판독 스키마가 없고 `server-ai.md` §7 표가 정본이다. 미러는 `pro-68` → `dev` 직전(사용자 결정) |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 에 server 쪽 숫자는 없다. ai 가 처리기 없는 사건을 지운다는 것은 §7 계약 문장이다. ai 가 회의 분석 때만 지식 색인을 따라잡는다는 것은 추가안 조사(10/27) 기준이고 spec 이 「다시 열어 보지 않았다」고 적었다 — 이 plan 은 그 사실에 기대지 않는다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 컨트롤러에 서비스 하나가 늘어 `AbstractWebTest` 목에 더한다(`GetProjectKnowledgeChangesService` 와 같은 자리). `ProjectKnowledgeQueryDao` 에 메서드가 늘지만 구현은 하나다(`ProjectKnowledgeQueryDaoImpl`). `ApproveMeetingReviewHandler` 의 생성자에 `OutboxEventRepository`·워크스페이스 ID 가 늘어난다 — 이 클래스를 직접 만드는 단위 시험은 없다(`ApproveMeetingReviewServiceIT` 는 컨텍스트). 새 발행기는 `OutboxDispatcher` 를 구현해 등록만 하면 발행기 목록이 집는다. 마이그레이션은 `outbox_events` 에 INSERT 만 하고 다른 표를 바꾸지 않는다 |
| 되돌리기 | 복구 비용은 얼마인가 | 경로·사건은 revert 로 되돌아간다. 채우기는 아웃박스 행을 더할 뿐이라, 되돌리려면 그 종류의 미발행 행을 지운다(SQL 주석). 이미 나간 사건은 ai 색인이 server 원본에서 다시 만들 수 있는 사본이라 잃는 것이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문이 없다. 채우기는 Flyway(사용자 10/27), 미러는 `pro-68` → `dev` 직전(사용자)이다 |

## 무엇을 건드리나

모든 경로는 `<모듈>/src/main/kotlin/com/heymoa/` 아래다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| persistence `analysis/infra/persistence/ProjectApprovalPredicate.kt` | `projectIncluded()` 하나 | `recordOnly()` — `included` · `DECISION`/`ACTION_ITEM` · `projectSelected=false` |
| core `project/application/dto/MeetingRecordChange.kt` | (신규) | 변경분 한 줄. 항목 ID·판·노트·승인 판·종류·내용·담당(`Assignee`)·기한·인용 발화 ID |
| core `project/application/ProjectKnowledgeQueryDao.kt` | 지식 변경분 `changes` | `meetingRecordChanges(projectId, since, after, limit)` |
| persistence `project/infra/persistence/ProjectKnowledgeQueryDaoImpl.kt` | 지식 변경분 구현 | 검토본 ⋈ 항목 ⋈ 승인 기록, `recordOnly()`·`approvalVersion > since`·`itemId > after`, 항목 ID 순. 인용은 항목 엔티티의 컬렉션(배치 조회 100) |
| core `project/application/GetMeetingRecordChangesService.kt` | (신규) | `requireProject`(멤버·판 고정) 뒤 DAO, 담당 이름 풀이. 트랜잭션은 지식 변경분과 같다 |
| core `project/application/dto/MeetingRecordChangesResult.kt` | (신규) | 프로젝트 판·항목(담당 풀이 포함)·다음 항목 ID |
| api `project/presentation/api/ProjectKnowledgeController.kt` | 지식 변경분 메서드 | `GET /internal/v1/projects/{projectId}/meeting-records/changes` 메서드. 매개변수·검증·커서 코덱은 지식 변경분과 같다 |
| api `project/presentation/api/dto/MeetingRecordChangesResponse.kt` | (신규) | `{approvalVersion, items[], hasMore, nextCursor}` |
| core `project/domain/ProjectAnalysisOutboxEvent.kt` | 값 하나 | `MEETING_REVIEW_APPROVED` |
| core `project/application/ApproveMeetingReviewHandler.kt` | 승인 트랜잭션 | 승인 기록 뒤 같은 트랜잭션에 아웃박스 행. 재생 경로는 일찍 끝나 쓰지 않는다 |
| core `project/application/MeetingReviewApprovedDispatcher.kt` | (신규) | `Destination.AI` 로 보낸다(`NoteDeletedDispatcher` 와 같은 모양) |
| persistence `src/main/resources/db/migration/V{yyyyMMdd}_{HHmm}__meeting_review_approved_backfill.sql` | (신규) | 프로젝트마다 사건 1건. 승인자가 떠났으면 가장 먼저 들어온 ADMIN, 둘 다 없으면 건너뜀 |
| 시험 | — | 루트 `GetMeetingRecordChangesServiceIT`, `ApproveMeetingReviewServiceIT` 에 사건 단언, core `MeetingReviewApprovedDispatcherTest`, api `ProjectKnowledgeControllerDocsTest` 에 경로 문서 |

**배치를 여기서 정한 것**

- 변경분 서비스·DAO 는 지식 변경분 옆(project 도메인)이다. 승인 기록과 프로젝트 판을 project 가 갖고, 검토본을 읽는 것은 project → analysis 허용 방향이다(rule `architecture` 「회의 검토본 확정은 프로젝트 소속」).
- 응답 커서는 `ProjectKnowledgeChangeCursorCodec` 을 그대로 쓴다. 모양(`판:항목 ID`)이 같아 둘로 나눌 까닭이 없다.
- 담당 이름은 `AssigneeHandler.resolve(assignees, workspaceId)` 로 한 번에 푼다. 노트마다 `resolveOnNote` 를 부르면 노트 수만큼 조회가 늘고, 같은 워크스페이스라 결과가 같다.

## 순서

### 1. 회의록 항목 변경분 경로

- 바꾸는 것: `recordOnly()`, DTO, DAO 메서드와 구현, 서비스, 컨트롤러·응답, `AbstractWebTest` 목, DocsTest
- 검증: `GetMeetingRecordChangesServiceIT` — 반영 결정·회의록 전용 결정·회의록에서 뺀 결정 중 전용 하나만 나온다, `since` 가 그 승인 판이면 빈다, 이어 읽기 중 판이 오르면 충돌, 다른 워크스페이스는 `requireProject` 와 같은 예외, 담당·인용이 실린다. `./gradlew :core:build :api:test --tests '*ProjectKnowledgeControllerDocsTest'` · `./gradlew test --tests '*GetMeetingRecordChangesServiceIT' --tests '*GetProjectKnowledgeChangesServiceIT' --tests '*BoundaryRuleTest' --tests '*PackageLayoutTest'`
- 되돌리기: 이 커밋만 revert

### 2. 회의 승인 사건

- 바꾸는 것: enum 값, 발행기, `ApproveMeetingReviewHandler` 의 아웃박스 쓰기
- 검증: `MeetingReviewApprovedDispatcherTest`(목적지 `AI`·봉투 그대로). `ApproveMeetingReviewServiceIT` — 승인 1건에 사건 1건(페이로드 키 여섯), 같은 요청 재생에 늘지 않음, 승인이 실패해 롤백되면 사건 없음. `./gradlew :core:test --tests '*MeetingReviewApprovedDispatcherTest'` · `./gradlew test --tests '*ApproveMeetingReviewServiceIT'`
- 되돌리기: 이 커밋만 revert. 이미 쌓인 아웃박스 행은 발행기가 없으면 집히지 않는다 — 지우려면 그 종류의 PENDING 행을 지운다

### 3. 채우기 마이그레이션

- 바꾸는 것: `V{만든 시각}__meeting_review_approved_backfill.sql`. 되돌릴 계획을 주석에 적는다
- 검증: 시험 DB 는 비어 있어 기동 때 마이그레이션이 0행으로 지나간다(전체 관문이 본다). SQL 의 대상 고르기는 같은 SELECT 를 시험 컨텍스트에서 데이터를 넣고 돌려 확인한다 — 일회성 마이그레이션을 되읽는 시험은 남기지 않는다(rule `testing`), 확인은 PR 의 Verification 에 적는다
- 되돌리기: 미적용 환경이면 파일 revert. 적용된 환경은 번호를 옮기지 않는다 — 되돌릴 일이 생기면 미발행 행을 지운다

## 마지막 관문

3단계 뒤 `./gradlew spotlessCheck build` 를 통째로 한 번 돌린다. CI 는 평소 시험을 돌지 않으므로(APP-718) 로컬이 유일한 시험 관문이다. 그 뒤 `./gradlew clean openapi3` 로 경로 수가 하나 늘었는지(158 → 159) 본다.

## 안 하는 것

- ai 처리기·색인·검색(APP-1462), MCP 검색 도구(APP-1463)
- docs 계약 미러 — `pro-68` → `dev` 직전(사용자 결정)
- 승인 취소·재승인 — 지원하지 않는다

---

<!--
규약
- 날짜를 쓰지 않는다. 순서는 이슈 번호가, 시점은 git 과 Linear 가 안다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-nnn-<slug>/plan.md 에 저장한다.
- 보조 문서는 같은 이슈 폴더의 docs/ 아래에만 저장한다.
-->
