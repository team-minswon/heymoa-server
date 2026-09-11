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

### 2-2. 사람의 할 일 생성·수정·목록·이력

- 바꾸는 것: spec 「할 일」의 공개 경로 넷 — 프로젝트 할 일 목록·생성·수정(판 CAS)·이력. 워크스페이스 멤버 누구나, 삭제 없이 취소 상태.
  생성·값이 바뀐 수정은 프로젝트를 잠그고 `approvalVersion` 을 올린다. 값이 같은 수정은 판도 이력도 늘리지 않는다.
  이력 행은 확정 기록 또는 바꾼 사람 중 하나를 갖는다(`project_task_revisions.changed_by`, V46 제자리 수정).
  회의가 끝낸 할 일은 사람이 고치지 못한다(충돌)
- 담당·기한은 지금 원문 두 칸 그대로 둔다. 구조화는 「담당과 기한」 조각에서 할 일·검토 항목·AI 계약을 한꺼번에 바꾼다
- 안 하는 것: 내부 할 일 조회(AI 필드 모양이 APP-569 spec 을 기다린다), 판 이후 변경분 조회와 판 번호 스탬프(heymoa-ai 재검토 중)
- 검증: `./gradlew test --tests '*ProjectTask*' --tests '*ApproveMeetingReview*' --tests '*ProjectKnowledge*'` 과 `clean openapi3` —
  할 일 경로 넷만 더해진다

## 마지막 관문

`./gradlew spotlessCheck build` 를 1단계 끝에 한 번 통째로 돌린다. APP → PRO 는 PR 없이 합치므로 여기서 안 걸리면 PRO → `dev` PR
까지 아무 데서도 안 걸린다. 합치기 전에 heymoa-ai 세션에 바뀐 값의 뜻(근거 id, 노드 revision, 관계 끝점 revision, 할 일 current)을
정리해 보낸다.

### 2-3. 확정 간소화

두 번에 나눈다. **2-3a** 는 확정 본문·기준 검사·확정 트랜잭션(할 일 승격·종료할 노드·회의 안 관계 저장)이고, 비교 파이프라인은 컴파일이
되는 채로 남긴다. **2-3b** 가 COMPARISON 목적·비교 스키마와 관계·할 일 종료 칼럼을 지운다. 관계는 분석이 제안(PROPOSED)한 것만 저장하고
UNCERTAIN 은 검토 화면 표시로만 둔다.

- 바꾸는 것: spec 「확정」「확정 전 비교 제거」.
  - 본문을 요청 ID·검토본 ID·검토본 판·종료할 노드 id 목록으로 바꾼다. 워크스페이스·프로젝트는 노트에서 읽고, 잠금 순서(권한 → 프로젝트 → 노트)는 그대로 둔다.
  - 기준 검사는 회의 시작자·종료 → 최신 분석 요청의 성공 콜백 → 검토본 판 CAS → 종료할 노드가 현재 노드인지 뿐이다.
    `ReadMeetingRelationsReadinessHandler`·비교 대조·원본 대조(`SOURCE_CHANGED`)를 지운다.
  - 한 트랜잭션에서 동결 → 포함된 할 일 항목마다 할 일 생성(`linkTask`) → 종료할 노드 종료 → 관계 저장 → 판 +1.
  - 관계는 최신 성공 분석 콜백의 RELATIONS 관계 중 두 끝점이 포함된 검토 항목으로 풀리는 것만 쓴다. 원장 명제 참조(proposalId·판)는
    검토 항목의 `originalProposalRef` 로 찾고, 할 일 항목이면 방금 만든 할 일이 끝점이다. 프로젝트 노드·할 일 끝점은 AI 계약이 정해진 뒤 2-7 에서 더한다
  - COMPARISON 목적과 그 보관·전송·수신·리더·요청 작성기, 확정 효과 DTO(additions·updates·relations), 관계 종료 칼럼·전파,
    할 일 종료(`ended_at`·`ended_by_approval_id`·이력 `ended`, `revise` 의 current)를 지운다. 관계·노드 조회의 현재 판정은 끝점 현재성으로 계산한다
- 2-3b 에서 할 일은 종료하지 않고 상태로 마치므로 할 일 응답의 `current` 와 이력 응답의 `ended` 도 뺀다. 관계 조회의 `current` 는
  남기되 끝점 노드의 종료로 계산하고, 확장 조회의 `currentOnly` 는 끝난 노드 끝점이 없는 관계만 거른다
- 검증: `./gradlew test --tests '*Approve*' --tests '*ProjectKnowledge*' --tests '*ProjectAnalysisCallback*' --tests '*ProjectSummary*' --tests '*MeetingApproval*' --tests '*ProjectTask*'`
  과 `clean openapi3` — 프로젝트 분석 콜백 스키마가 요약 성공·실패 둘로 줄고, 확정 본문이 바뀌고, 할 일 응답에서 `current`·`ended` 가 빠진다
- 되돌리기: revert. V46 제자리 수정이라 로컬 DB 는 다시 만든다

### 2-4. 계기·흐름 상태·재요청

세 번에 나눈다. **2-4a** 는 화자 분리 완료 이벤트와 커밋 뒤 자동 요청(`RequestMeetingAnalysisHandler`·리스너, 테스트 프로필에서는
`analysis.auto-request: false`)이다. **2-4b** 는 `CreateMeetingReviewHandler` 로 내린 검토본 생성을 RELATIONS 성공 콜백 저장 트랜잭션에서
부르고 공개 `POST …/meeting-review` 를 없앤다. **2-4c** 가 흐름 상태 조회·분석 재요청이다.

- 바꾸는 것: spec 「계기와 전송」「흐름 상태」「분석 결과와 검토본」의 검토본 생성.
  - `ReceiveDiarizationResultService` 가 `completeMapping` 한 트랜잭션에서 화자 분리 완료 이벤트를 낸다. `awaitReview(FAILED)` 는 내지 않는다
  - analysis 도메인 리스너가 화자 분리 완료 이벤트와, 화자 분리 잡이 없는 노트의 회의 종료 이벤트를 `AFTER_COMMIT` 에서 받아
    남아 있는 `analysisDispatchExecutor` 로 넘긴다. 회의 시작자로 요청 행을 보관(`CaptureMeetingAnalysisRequestService`)하고 보낸다
    (`DispatchMeetingAnalysisRequestHandler`). 구형 `analysis_jobs` 행이 있거나 최신 요청이 종결 전이면 건너뛴다. 스위퍼는 없다
  - `CreateMeetingReviewService` 를 핸들러로 내리고 `ReceiveMeetingAnalysisCallbackService` 가 RELATIONS 성공 콜백을 저장하는 트랜잭션에서
    검토본을 만든다. 공개 `POST …/meeting-review` 를 없앤다
  - 흐름 상태 조회 `GET /v1/notes/{noteId}/analyses/flow` 와 분석 재요청 `POST /v1/notes/{noteId}/analyses`(`202`). 기존 노트 하위 경로의
    명사형 컬렉션(`/analyses/latest`)에 맞췄다(사용자 결정). 상태는 spec 표 순서로 조회 때 계산하고, 분석 상한은 `analysis.request-timeout` 하나다.
    재요청은 회의 시작자만, 분석 실패·요청 전에서만 새 요청 ID 로 보관하고 같은 스레드에서 보낸다. 화자 분리 실패 노트의 재요청은 화자 분리
    복구 없이 분석만 요청한다(spec 「계기와 전송」의 복구 흐름은 뒤로 미룬다)
- 테스트 영향: 검토본 생성 서비스를 부르던 `MeetingReviewServiceIT`·`MeetingAnalysisRegenerationIT`·`MeetingReviewController*Test`·
  `MeetingApprovalStorageIT` 는 핸들러나 콜백 수신으로 검토본을 만든다
- 검증: `./gradlew test --tests '*MeetingReview*' --tests '*MeetingAnalysis*' --tests '*Diarization*' --tests '*EndMeeting*' --tests '*Approv*'`
  과 `clean openapi3` — `POST …/meeting-review` 가 빠지고 흐름 상태·재요청 경로가 더해진다

### 2-5. 담당·기한 구조화

한 커밋이다. 저장 모양이 바뀌면 검토 항목·할 일·지식 조회·action-context·개념 요약 입력이 한꺼번에 컴파일 경계를 넘는다. 모양은 APP-569
spec `a549e0f` 의 `PersonAssigneeBody`·`SpeakerLabelAssigneeBody`·`CalendarDate` 와 같다.

- 저장: 검토 항목·할 일·할 일 이력의 `assignee_text`·`due_text` 를 `assignee_type`(USER·GUEST·SPEAKER_LABEL)·`assignee_id`
  (사람 id, 회의 라벨이면 노트 id)·`assignee_label`·`due_date DATE` 로 바꾼다(V46 제자리). 도메인은 담당 값 객체 하나와 `LocalDate`
- 입력: 검토 항목 추가·수정은 사람(`USER`·`GUEST` + id)·회의 라벨(`SPEAKER_LABEL` + label, 노트는 경로의 노트)·없음, 기한은 날짜.
  할 일이 아닌 항목의 담당·기한과 워크스페이스 밖 사람은 400. 수정의 생략은 유지, null 은 해제
- 할 일 API: 생성은 사람·없음만 받는다. 수정은 읽은 회의 라벨(`{type, noteId, label}`)을 그대로 보내 유지할 수 있고, 새로 고르는 것은 사람뿐이다
- 조회 풀이: 담당 풀이 핸들러가 사람 담당에는 조회 시점 이름을 붙이고, 회의 라벨 담당은 그 노트에서 그 라벨의 발화마다 발화별 지정 →
  라벨 지정 순으로 참여자를 찾아 모두 한 참여자면 그 계정·임시 참여자로, 아니면 노트·라벨 그대로 내린다. 응답은 사람 `{type, id, name}`,
  라벨 `{type, noteId, label}`
- 확정은 검토 항목의 담당·기한을 그대로 할 일로 옮긴다(확정 때 풀이 없음)
- action-context 의 문자 한도는 내용·전사·발화별 이름만 센다. 담당·기한은 구조값이라 뺐다
- 검증: `./gradlew test --tests '*MeetingReview*' --tests '*ProjectTask*' --tests '*Approv*' --tests '*ActionContext*' --tests '*ProjectKnowledge*' --tests '*ProjectSummary*' --tests '*AssigneeHandler*'`
  과 `clean openapi3` — 담당·기한 필드 모양이 바뀐다

### 2-7-0. 부분 재생성 제거

새 흐름은 재요청도 새 요청 ID 로 모든 영역을 보내므로 이전 실행을 재사용하는 부분 재생성을 지운다(사용자 결정). 2-7a 가 요청 입력을
바꾸면 부분 재생성의 교환 fixture 바이트 대조가 모두 깨지는데, 쓰지 않는 경로라 고쳐 둘 이유가 없다.

- 요청 보관은 `(userId, noteId, requestId)` 만 받는다. `previousRequestId`·`expectedReviewVersion`·`requestedRegions` 인자,
  검토본 스냅샷 입력, 이전 실행 결과 재사용 대조, 원본 스냅샷 보관·대조(`source_snapshot` 칼럼, V46 제자리)를 없앤다
- 콜백 대조는 `previousRunId` 가 null 이고 `retainedResults` 가 비어 있어야 한다. 두 필드는 AI 계약상 필수라 읽기는 남긴다
- 확정의 검토본 판 대조(`ReadMeetingReviewSnapshotHandler`)는 확정이 쓰므로 남긴다
- 지우는 테스트: 부분 재생성 IT, 검토본 교환 API 테스트와 그 fixture, 검토본 스냅샷을 싣는 요청을 보던 검토 서비스 IT 사례
- 검증: `./gradlew test --tests '*MeetingAnalysis*' --tests '*MeetingReview*' --tests '*Approv*' --tests '*RequestMeetingAnalysis*'`

### 2-7a. 분석 요청 입력

APP-569 `a549e0f` 제안 파일 이름대로 요청을 바꾼다. AI 는 이 필드들을 필수로 받는다.

- 최상위: `workspaceId`(노트의 프로젝트의 워크스페이스)·`requestedBy`(요청 보관자, 자동 계기는 회의 시작자). 결과를 바꾸지 않아 `inputs` 밖
- `inputs`: `analysisDate`(회의 종료 시각의 `Asia/Seoul` 날짜)·`approvalVersion`(같은 읽기의 프로젝트 판)·`participants`
  (참여 행의 계정 또는 임시 참여자와 이름, `{type, id, name}`)·`agendas`(2-6 전까지 빈 목록)·발화마다 `startedAtMs`
- 화자 id 는 지정과 무관하게 `label:{라벨}` 이고, 라벨 없는 발화는 null 이다. `speakers` 의 이름은 라벨 지정 참여자의 이름
- 요청 영역에 SUMMARY 를 더한다. 콜백의 SUMMARY 결과는 모양을 보지 않고 원문으로만 보관한다(읽는 쪽은 2-8)
- 검증: `./gradlew test --tests '*MeetingAnalysis*' --tests '*RequestMeetingAnalysis*' --tests '*ExposedEnumContract*'`

### 2-7b. RELATIONS 결과 수신

APP-569 `a549e0f` 의 `MeetingRelationsBody` 셋을 받는다. 서버는 관계 종류를 해석하지 않는다.

- 리더: `assignments`·`projectRelations`·`taskChanges` 를 읽는다. 담당 참조는 화자(`SPEAKER` + `speakerId`)·참여자
  (`PARTICIPANT` + `participantType`·`id`)이고, 값과 후보를 함께 내면 거절한다. 셋이 없는 이전 콜백은 빈 목록으로 읽는다
- 수신 대조: 담당은 할 일 명제에만, 화자는 요청 `speakers` 에, 사람은 요청 `participants` 에 있어야 한다. 프로젝트 관계의 도착은 이
  프로젝트의 노드나 할 일, 할 일 변경의 대상은 이 프로젝트의 할 일이어야 한다. 어기면 콜백 전체를 거절한다
- 검토본 1판: 할 일 항목의 담당·기한을 분석 값으로 채운다. 화자 `label:{라벨}` 은 회의 라벨 담당, 참여자는 사람 담당이다
- 확정: 제안(PROPOSED) 프로젝트 관계 중 출발이 포함 항목이고 도착이 이 프로젝트의 노드·할 일인 것을 이번 회의 인용과 함께 저장한다.
  `endsTarget` 은 저장하지 않는다(끝낼 노드는 사람이 확정 본문으로 고른다)
- 검증: `./gradlew test --tests '*MeetingAnalysis*' --tests '*ReceiveMeetingAnalysisCallback*' --tests '*Approv*' --tests '*MeetingReview*'`

### 2-7-1. 확정의 원장 대조 제거

확정은 검토본 판만 대조한다(사용자 결정, spec 의 "원본 대조를 두지 않는다"와 같다). 검토본을 만들 때 기억한 원장 명제 판이 앞서
나갔거나 포함 항목의 명제가 철회됐다는 이유로 거절하던 `ReadMeetingReviewSnapshotHandler` 를 지운다. 회의 종료 뒤 늦은 실시간 분석
실행이 원장을 바꾸면 다시 읽기·항목 수정·재요청 어느 것으로도 풀 수 없어 그 노트를 영구히 확정할 수 없었다.

- 확정 기준 읽기는 검토본을 `findByNoteIdForUpdate` + `requireVersion` 으로만 읽는다. 원장 대조에만 쓰던 분석 원본 읽기도 뺀다
- 검증: `./gradlew test --tests '*Approv*' --tests '*MeetingApproval*'`

### 2-7-2. 분석 도메인의 쓰지 않는 코드 정리

분석 도메인 흐름을 전면 재검토해 운영에서 부르지 않는 코드와 새 흐름에서 생길 수 없는 분기를 지운다(사용자 결정). 동작은 바뀌지 않는다.

- 구형 레인: 후보 원장 캡처 체인과 저장소, 구형 항목 저장소, 구형 콜백 DTO·저장 커맨드·AI 오류 DTO, `AnalysisJob` 의 워치독 필드와
  종료 상태 가드. 구형 표는 구형 노트 표시·대상 아님 판정·챗봇이 읽어 남긴다
- 새 흐름: 같은 요청 ID 재보관 수렴과 그 사유, 테스트만 부르던 `CaptureMeetingAnalysisRequestService`·`ReadMeetingAnalysisSourceService`·
  `CreateMeetingReviewHandler.invoke`, `findByRunId`, `readStored` 별칭, 두 번 보던 `autoRequest`, 영수증의 재사용 결과 세부 검증과
  아무도 읽지 않는 영수증·원본 필드, 쓰지 않는 거절 사유. RELATIONS 성공 판정은 영수증 한 곳으로 모은다
- 검증: 분석·검토·확정·구형 조회·노트 맥락 테스트와 `./gradlew spotlessCheck build`

### 2-7-3. 검토 항목 참조 제거

요청이 검토본을 싣지 않으므로 분석 결과의 참조는 원장 명제 `{proposalId, revision}` 뿐이다. 검토 항목(REVIEW) 참조는 수신 범위에서 늘
거절되고 확정에서 풀 일이 없다.

- `MeetingReferenceType`, 참조 요청의 두 모양, 끝점 종류 일치 규칙(`ENDPOINT_TYPE_MISMATCH`), 확정의 REVIEW 해석 분기를 지운다
- 확정 IT 는 실제 원장 명제를 만들고 검토 항목이 그 판을 기억하게 다시 쓴다
- 검증: `./gradlew test --tests '*Approv*' --tests '*MeetingAnalysis*' --tests '*ReceiveMeetingAnalysisCallback*' --tests '*MeetingReview*'`

### 2-7-4. action-context 제거

`GET /internal/v1/notes/{noteId}/review-items/{itemId}/action-context` 는 부르는 곳이 없다(heymoa-ai 포함). spec 성공 기준에서 빼고
(`docs/app-563/post-meeting-flow @ b0c6b68`) 경로 전체를 지운다(사용자 결정).

- 컨트롤러·서비스·조회 DAO·지표·요청·응답 DTO, 예외 셋과 오류 코드 `ACTION_CONTEXT_*` 셋, 테스트 셋
- 검증: `./gradlew spotlessCheck build` 와 `clean openapi3` — 내부 경로 하나와 오류 코드 셋이 계약에서 빠진다

### 2-7c. 검토 조회의 분석 제안

검토 조회·항목 추가·수정 응답이 검토 항목마다 최신 분석의 대체·기존 할 일 변경 제안을 싣는다. 제안은 표로 풀지 않고 최신 분석 요청의
성공 콜백 원문을 읽는다(spec 「분석 결과와 검토본」).

- 대체(`replacements`): 그 항목의 원장 명제에서 나간 제안(PROPOSED) 프로젝트 관계 중 `endsTarget` 인 것. 받으려면 확정의 끝낼 노드로 준다
- 기존 할 일 변경(`taskChanges`): 그 명제의 변경 제안. 상태·담당·기한은 null 이면 그대로, 담당·기한의 `value` 가 null 이면 해제다.
  제안 담당은 조회 때 풀고, 풀리지 않으면 해제로 보이지 않게 담당 변경을 뺀다. 받으려면 할 일 API 로 고친다
- 사람이 추가한 항목은 원장 명제가 없어 제안이 없다
- 검증: `./gradlew test --tests '*MeetingReview*'` 와 `clean openapi3` — 검토 응답에 두 목록이 더해진다

### 2-6. 사전 안건

spec 「사전 안건」 그대로다. 노트에 붙고, 노트 멤버가 회의 전·중에 만들고 고치고 지우며, 회의가 끝나면 동결한다. 회의 분석 요청의
입력으로만 쓰이고 검토본·지식 노드·관계 끝점이 되지 않는다.

- 저장: `note_agendas`(id·노트·내용·만든 사람, 노트 삭제 시 함께 삭제). V46 제자리. 판(CAS)은 두지 않는다
- API: `GET·POST /v1/notes/{noteId}/agendas`, `PUT·DELETE /v1/notes/{noteId}/agendas/{agendaId}`. 쓰기는 회의 종료와 같은 노트 행
  잠금을 잡고, 회의가 끝났으면 `MEETING_ALREADY_ENDED`(409) 다. 없는 안건은 404
- 분석 입력: 원본 읽기가 같은 스냅샷에서 안건을 읽어 요청 `inputs.agendas` 에 `{agendaId, content}` 로 싣는다
- 검증: `./gradlew test --tests '*NoteAgenda*' --tests '*MeetingAnalysisRequest*'` 와 `clean openapi3` — 노트 사전 안건 경로 넷이 더해진다

### 2-8. 챗봇 노트 맥락

spec 「챗봇 노트 맥락」 그대로다. `GET /internal/v1/notes/{noteId}/context` 의 `analysis{overview, actionItems, decisions}` 모양은 두고 원천만
바꾸며, 승인 전 여부 `pendingApproval` 하나를 더한다.

- 구형 분석이 성공한 노트: 지금처럼 구형 결과(`pendingApproval=false`)
- 검토본이 있는 노트: 개요는 최신 분석 요청의 SUMMARY 헤드라인·리드 문장, 결정은 포함된 결정 항목. 할 일은 확정 전이면 포함된 할 일 항목,
  확정 뒤면 승격된 할 일의 현재 상태(진행 중·완료·취소). `pendingApproval` 은 확정 전이면 true
- 분석 전 노트: `analysis` 는 null
- 워크스페이스 노트 목록의 `hasAnalysis` 는 구형 성공 분석이나 검토본이 있으면 true
- 검증: `./gradlew test --tests '*InternalNoteContext*' --tests '*InternalWorkspaceNotes*' --tests '*InternalAgentContext*'` 와 `clean openapi3`
  — 노트 맥락 응답에 `pendingApproval` 이 더해진다

## 2단계 남은 조각

spec 이 `docs/app-563/post-meeting-flow @ 2d08d80` 에서 간소화안으로 바뀌었다 — 확정 전 비교와 확정 뒤 재점검이 없고, 사람이 검토에서
대체와 기존 할 일 변경을 고르며, 확정 한 번이 할 일 승격·노드 종료·분석 관계 저장을 쓴다. 조각마다 풀어 주실 때 plan 절을 더한다.

| 조각 | 무엇 |
|---|---|
| 2-3 확정 간소화 | COMPARISON 요청·수신·리더 제거, 확정 본문을 종료할 노드 목록으로 교체, 확정이 할 일 승격·노드 종료·분석 관계 저장, 관계 종료 칼럼·전파와 할 일 종료 제거, `SOURCE_CHANGED`·`REVIEW_STALE` 제거 |
| 2-4 계기·흐름 상태·재요청 | 화자 분리 완료·회의 종료 이벤트로 요청 보관·전송, 성공 콜백에서 검토본 생성(공개 생성 경로 제거), 흐름 상태 조회, 분석 재요청, 분석 상한 설정 |
| 2-5 담당·기한 구조화 | 사람·회의 라벨·없음과 날짜, 조회 때 한 번 풀이 — 검토 항목·할 일·지식 조회·action-context |
| 2-6 사전 안건 | 노트 사전 안건 CRUD, 회의 종료 뒤 동결, 분석 입력 |
| 2-7 분석 입력·결과 리더 | APP-569 spec `a549e0f` 이름대로. 요청 최상위 `workspaceId`·`requestedBy`, `inputs` 의 `analysisDate`(회의 종료 날짜)·`approvalVersion`·`participants`·`agendas`, 발화마다 `startedAtMs`(`TranscriptSegmentProjection.startedAtMs`). RELATIONS 의 `assignments`·`projectRelations`(`endsTarget`)·`taskChanges`(`status`·`assignee`·`due`) 와 SUMMARY 수신, 검토 조회 제안 표시 |
| 2-8 챗봇 노트 맥락 | 검토본·확정 결과로 원천 전환, 승인 전 표시 |

## 안 하는 것

- 실시간 전사 분석 입력의 사전 안건 — 별도 이슈
- heymoa-ai 의 판정·색인·`openapi3-ai.yml` 반영 — [APP-569](https://linear.app/minswon/issue/APP-569)
- 검토·저장·할 일·사전 안건 화면 — [APP-464](https://linear.app/minswon/issue/APP-464)
