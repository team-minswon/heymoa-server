# 회의 뒤 분석 흐름의 서버 계기와 이력 — 구현 순서

- 이슈: [APP-563](https://linear.app/minswon/issue/APP-563)
- spec: docs `origin/docs/app-563/post-meeting-flow:projects/PRO-34-회의-결과-확정과-프로젝트-연결/spec/APP-563/spec.md` @ `6c63c69`
- 프로젝트 브랜치: `pro-34/회의-결과-확정과-프로젝트-연결` ← `dev`
- APP 브랜치: `feat/app-563/post-meeting-flow` ← `pro-34/회의-결과-확정과-프로젝트-연결`
- 병합: APP → PRO 는 `merge-worktree.sh` squash, PRO → `dev` 는 rebase (프로젝트 마감 때 PR 하나)
- 검증: `./gradlew spotlessCheck build`

spec 은 코드 대조와 heymoa-ai 세션과의 경계 확인으로 여러 번 고쳤고(`71605a1` → … → `6c63c69`, Linear ③ 댓글), 마지막에
프로젝트 지식 저장 모델을 바꿨다. 승인 지식을 따로 복사하지 않고 **확정된 검토본의 포함 항목(할 일 제외)이 곧 지식 노드**이며,
할 일과 사전 안건은 별도 대상이다. 이 plan 은 그 spec 을 두 단계로 나눠 구현한다.

- **1단계 — 저장소 이관(지금).** 승인 지식 표를 지우고 기존 기능(확정 쓰기, 지식 조회·확장 조회, 개념 요약, 비교 입력)을 새
  저장소로 옮긴다. 밖으로 나가는 계약 모양(항목 id·revision·current·taskStatus·evidence, 관계 끝점)은 그대로 투영해
  heymoa-ai 와 계약 미러가 이 단계에서 흔들리지 않게 한다.
- **2단계 — 새 기능(보류).** 사용자 결정으로 미뤘다. 할 일 직접 생성·수정 API, 사전 안건, 담당·기한 구조화, 화자 분리 완료 계기와
  스위퍼, 확정 축소와 재점검 편입, 흐름 상태, 챗봇 노트 맥락 전환, 구형 분석 생성 제거가 여기 있다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 1단계는 어긋나지 않게 투영한다. docs `openapi3-server.yml` @ `d900ce8` 의 지식 조회·개념 요약·비교 콜백·확정 응답 모양을 유지하고 값의 뜻만 바뀐다: 근거 id = 발화 id(발화당 한 줄, `originalProposalRef` null), 노드 revision = 동결 판, 관계 끝점 revision = 끝점의 현재 판, 할 일 current = 종료 여부. heymoa-ai 의 스냅샷·확장 조회 검사(`input.py:108-131`, `knowledge_graph.py:119-124`)가 거절하지 않는 조건이고 APP-569 세션과 확인했다. 2단계의 계약 변경은 spec 헤더의 목록대로다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 1단계에 잰 숫자가 필요 없다. 근거 복사를 없애는 전제(회의 종료 뒤 발화 텍스트 불변)는 코드로 확인했다 — `TranscriptSegment.text` 는 `val`, 종료 뒤 발화 생성 경로 없음, 노트 삭제는 확정 가드가 막음 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 확인했다. 승인 지식 참조는 main 약 70개 파일(확정 쓰기 25, 지식 조회 25, 개념 요약 11, 비교 10)이고, 응용 DTO(`ProjectKnowledgeItem`·`Relation`·`Evidence`·`KnowledgeReference`)를 유지해 조회·요약·비교 서비스는 DAO 교체만으로 옮긴다. 옛 클래스를 쓰는 테스트는 10개 파일과 비교 fixture `manifest.json` 이다. 마이그레이션은 `origin/dev` 최댓값이 `V45` 이고 `V46` 은 `pro-34` 에만 있어 새 번호 없이 다시 쓴다(사용자 결정) |
| 되돌리기 | 복구 비용은 얼마인가 | `pro-34` 가 `dev` 에 들어가기 전이라 운영 데이터가 없다. 이관 커밋을 revert 하면 옛 스키마로 돌아가고, 이미 새 `V46` 으로 띄운 로컬 DB 는 Flyway 체크섬이 어긋나 비워야 한다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 1단계를 막는 것은 없다. 남은 열린 질문(편입 검증 범위, 사전 안건 판 고정, 상한 값, `SOURCE_CHANGED` 빈도, 부분 편입)은 모두 2단계에 닿는다 |

**spec 이 정하지 않아 1단계에서 정한 자리.**

- 기존 확정 API(추가·갱신·관계를 사람이 보냄)를 새 저장소에 맞춘다: 추가된 할 일 항목은 할 일을 만들고, 할 일 대상 갱신은 할 일 판을 올리며,
  노드 대상 갱신은 내용이 바뀌거나 `current=false` 면 옛 노드를 끝내고(지지 항목이 후속 노드) 아니면 재언급으로 지지 노드를 끝낸다.
  노드·할 일이 끝나면 닿은 관계도 같은 확정으로 끝낸다. 이 적용 규칙은 2단계의 재점검 편입이 그대로 이어받는다.
- 노드에 담당·기한·업무 상태를 바꾸는 갱신은 요청 오류(`ProjectKnowledgeItemInvalidException`)다.
- 확정 결과의 "검토 항목 → 무엇이 됐나"는 따로 적지 않고 검토 항목 행(할 일 대응 칼럼)에서 다시 읽는다.

## 건드리는 것 (1단계)

경로는 `src/main/kotlin/com/heymoa/` 아래다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V46__pro_34_meeting_results_and_project_knowledge.sql` | 승인 지식 표 포함 | 승인 항목·판 이력·근거·조인 표 셋·`meeting_approval_items` 삭제, 검토 항목 종료·할 일 대응 칼럼, `project_tasks`·`project_task_revisions`, `knowledge_relations`(끝점 종류+id)·`knowledge_relation_evidence`(발화 FK), 요약 출처 근거 발화 FK |
| `project/domain/ApprovedKnowledge{Item,ItemRevision,ItemValues,Evidence,Relation}.kt` | 승인 지식 엔티티 | 삭제 |
| `project/domain/{KnowledgeEndpoint,KnowledgeRelation,ProjectTask,ProjectTaskRevision}.kt` | (신규) | 끝점, 관계, 할 일과 판 이력 |
| `analysis/domain/{MeetingReview,MeetingReviewItemRecord}.kt` | 동결 뒤 수정 불가 | 종료·할 일 대응 칼럼, 동결 예외인 종료 메서드 |
| `project/domain/{MeetingApproval,MeetingApprovedItem,ProjectSummaryStatementSource}.kt` | 매핑 컬렉션, 근거 id | 매핑 제거, 결과 값 객체, 근거 발화 칼럼 |
| `project/application/{ApprovedKnowledgeRepository,WriteApprovedKnowledgeItemHandler,WriteApprovedKnowledgeRelationHandler}.kt` | 쓰기 | 삭제. `ProjectKnowledgeRepository` 로 대체 |
| `project/application/{ApproveMeetingReviewHandler,RecordMeetingApprovalHandler}.kt` | 승인 항목 복사 | 위 적용 규칙 |
| `project/infra/persistence/{ProjectKnowledgeQueryDaoImpl,MeetingApprovalResultQueryDaoImpl,ProjectKnowledgeRepositoryImpl}.kt`, `project/application/dto/ProjectKnowledgeRows.kt` | 승인 표 조회 | 노드(확정된 검토 항목)와 할 일을 합친 조회, 끝점 현재 판 채우기, 발화 근거 |
| `src/test/kotlin/com/heymoa/support/fixture/Fixtures.kt` | `approvedRelation` | `approvedNodes`·`task`·`knowledgeRelation` |
| 확정·지식 조회·요약·비교 테스트 10개 파일과 `manifest.json` | 승인 지식 엔티티로 준비 | 새 조각으로 준비하고 뜻이 바뀐 단언을 고친다 |

## 순서 (1단계)

### 1. 스키마와 도메인·쓰기·조회 이관

- 바꾸는 것: 위 표의 main 전부. 한 번에 바꾼다 — 옛 엔티티를 지우면 쓰기·조회·요약·비교가 같이 깨져 중간 커밋이 컴파일되지 않는다.
- 검증: `./gradlew compileKotlin`
- 되돌리기: revert 로 끝난다

### 2. 테스트 이관

- 바꾸는 것: `Fixtures` 와 확정·지식 조회·요약·비교 테스트. 지워진 대상(승인 항목 판·근거 복사)을 보던 케이스는 새 규칙(노드 종료, 할 일 판, 발화 근거)을 보게 고치고, 대상이 없어진 케이스는 지운다.
- 검증: `./gradlew test --tests '*Approv*' --tests '*ProjectKnowledge*' --tests '*ProjectSummary*' --tests '*ProjectComparison*' --tests '*MeetingApproval*'`
- 되돌리기: 1 과 함께 revert 한다

### 3. 계약 생성과 대조

- 바꾸는 것: `./gradlew clean openapi3` 로 계약을 만들어 docs `contracts/specs/openapi3-server.yml` 과 diff 한다. 1단계는 경로·스키마 차이가 없어야 한다(설명 문구 제외).
- 검증: 위 diff. `clean` 을 빼지 않는다

## 2단계 순서

1단계 뒤 사용자가 조각 단위로 보류를 푼다. 푼 순서대로 여기 더한다.

### 2-1. 구형 분석 생성 경로 제거

- 바꾸는 것: spec 「구형 분석 생성 제거」의 없앨 것 — `EndMeetingService` 의 `AnalysisJob` 생성, `AnalysisController` 의 구형 요청과
  `dispatchAsync`, `RequestAnalysisService`·`AnalysisDispatchHandler`·`AnalysisCallbackController`·`PersistAnalysisResultService`·
  `RetryStaleAnalysisJobsService`·`AnalysisWatchdogScheduler`, `AnalysisProperties.watchdog` 과 설정 블록, `HeymoaAiApi` 의 구형 호출.
  남길 것 — `GET /v1/notes/{noteId}/analyses/latest`, `findLatestSucceededResultByNoteId`, `analysis_jobs` 행, `ai.callbackBaseUrl`.
  이 조각 뒤로는 새 회의에 분석이 붙지 않는다. 새 흐름의 계기가 들어올 때까지 `pro-34` 안에서만 그렇다
  회의 종료 응답은 분석 잡 id 가 없어져 `202 AnalysisResponse` 에서 `204` 로 바뀐다. heymoa-web 은 고려하지 않는다(사용자 결정)
- 검증: `./gradlew test --tests '*Analysis*' --tests '*EndMeeting*' --tests '*InternalToken*' --tests '*InternalNoteContext*'` 과
  `./gradlew clean openapi3` 대조 — 경로 둘(`POST /v1/notes/{noteId}/analyses`, `/internal/v1/callbacks/analyses/{analysisId}`)과
  `AnalysisResponse` 스키마가 빠지고 회의 종료 응답이 `204` 가 된다
- 되돌리기: revert 로 끝난다. heymoa-ai 의 구형 경로 제거(APP-569)와 순서가 무관하다 — 서버가 먼저 부르지 않게 될 뿐이다

## 마지막 관문

`./gradlew spotlessCheck build` 를 1단계 끝에 한 번 통째로 돌린다. APP → PRO 는 PR 없이 합치므로 여기서 안 걸리면 PRO → `dev` PR
까지 아무 데서도 안 걸린다. 합치기 전에 heymoa-ai 세션에 바뀐 값의 뜻(근거 id, 노드 revision, 관계 끝점 revision, 할 일 current)을
정리해 보낸다.

## 안 하는 것 (2단계로 보류)

- 할 일 직접 생성·수정 API와 이력 조회, 사전 안건 — 사용자 결정으로 보류
- 담당·기한 구조화와 확정·조회 풀이, 화자 분리 완료 계기와 킥+스위퍼, 확정 축소와 재점검 편입, 흐름 상태·재요청, 챗봇 노트 맥락 전환,
  구형 분석 생성 제거 — spec 그대로, 1단계 뒤 순서를 다시 쓴다
- heymoa-ai 의 판정·색인·`openapi3-ai.yml` 반영 — [APP-569](https://linear.app/minswon/issue/APP-569)
- 검토·저장·할 일·사전 안건 화면 — [APP-464](https://linear.app/minswon/issue/APP-464)
