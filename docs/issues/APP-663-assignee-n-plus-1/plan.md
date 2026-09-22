# 담당 풀기의 노트별 원본 읽기 제거 — 질의 하나, 판정 그대로

- 이슈: [APP-663](https://linear.app/minswon/issue/APP-663)
- spec: docs `origin/docs/app-663/assignee-n-plus-1:projects/_미분류/APP-663/spec.md` @ `ac79fec`
- 프로젝트 브랜치: 없음 (이슈에 프로젝트가 없다. APP-661 과 같은 모양으로 integration 에 직접 들어간다)
- APP 브랜치: `fix/app-663/assignee-n-plus-1` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash. PR 제목은 `[APP-663] …`. CI 가 PR 에서 같은 검증을 돈다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** 컨트롤러와 응답 DTO(`MeetingReviewResponse`·`ProjectTaskResult`·지식 조회 결과)를 건드리지 않는다. `ResolvedAssignee` 의 두 모양(사람·라벨)과 그 값이 같으므로 `clean openapi3` 결과가 같아야 한다 — 마지막 관문에서 확인한다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **운영 RDS 에서 잰 것이다.** 실행 380개 노트의 `proposal_changes` 루프를 psql 로 재현했고(7.7 s 터널 경유, 문장당 DB 0.3~0.6 ms), 사용자가 앱 로그에서 본 382문장·1.5초와 맞는다. 문장 수는 `AssigneeHandler.resolve` → `MeetingAnalysisSourceQueryDaoImpl.findByNoteId` → 실행마다 `ProposalQueryDao.findChangeIdsByRunId` 의 코드 경로에서 읽었다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **`resolve` 호출자 여섯, `assignable` 호출자 셋을 grep 으로 셌다.** `resolve`: `MeetingReviewController:97`, `ProjectTaskQueryDaoImpl:21·31`, `ProjectKnowledgeQueryDaoImpl:191`, `CreateProjectTaskService:48`, `UpdateProjectTaskService:62·68`. `assignable`/`assignableOnNote`: `UpdateMeetingReviewItemService:37`, `AddMeetingReviewItemService:42`, `CreateProjectTaskService:33`, `UpdateProjectTaskService:46`. 시그니처가 안 바뀌므로 호출부 수정은 없다. 마이그레이션 없음. 테스트 더블 없음 — `AssigneeHandler` 는 IT 로만 검사된다(`AssigneeHandlerIT`). `findByNoteId` 의 다른 호출자(`RequestMeetingAnalysisHandler`, 검토 원본 조회)는 실행별 count 의 값이 같으므로 영향 없다 |
| 되돌리기 | 복구 비용은 얼마인가 | **커밋 revert 로 끝난다.** 데이터·스키마 변경이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문이 없다. 판정 규칙 셋(발화별 지정 우선 · 「없음」도 원소 · 정확히 하나일 때만 사람)은 지금 코드 `AssigneeHandler.resolve` 의 `distinct` + `singleOrNull` 에서 읽었고 그대로 둔다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `analysis/application/SpeakerAssigneeQueryDao.kt` | (신규) | 포트. `effectiveParticipants(pairs: Collection<Pair<noteId, label>>): Map<Pair, Set<String?>>` 와 `hasUtterance(noteId, label): Boolean`. 결과 집합의 `null` 은 「지정 없음」 |
| `analysis/infra/persistence/SpeakerAssigneeQueryDaoImpl.kt` | (신규) | Querydsl. `transcriptSegment` 를 노트 IN · 라벨 IN 으로 읽고 `segmentSpeakerAssignment`(segmentId) · `speakerAssignment`(noteId, speakerLabel) 를 LEFT JOIN, `coalesce(segment.participantId, label.participantId)` 로 묶어 `(noteId, speakerLabel, participantId)` distinct. 노트 IN 과 라벨 IN 의 곱이 요청한 쌍보다 넓을 수 있으므로 Kotlin 에서 요청한 쌍만 남긴다 |
| `analysis/application/AssigneeHandler.kt` | 노트마다 `sources.findByNoteId` | `SpeakerAssigneeQueryDao` 로 쌍 집합 한 번. `sources` 의존 제거. ponytail 주석 삭제. `assignable` 의 라벨 분기는 `hasUtterance` |
| `analysis/infra/persistence/MeetingAnalysisSourceQueryDaoImpl.kt` | 실행마다 `proposalDao.findChangeIdsByRunId(run.id).size` | `proposalChange.runId` IN + `groupBy` 한 질의로 count 맵. `ProposalQueryDao` 의존 제거. 실험 브랜치 `실험/동시성-B` 커밋 `79bcfafe` 의 이 파일 변경을 그대로 가져온다 |
| `src/test/kotlin/…/analysis/application/AssigneeHandlerIT.kt` | 판정 하나(한 참여자로 지정됐을 때만 사람) | 판정 둘 추가: 발화별 지정이 라벨 지정을 이긴다 · 발화별 지정과 라벨 지정이 다른 사람이면 라벨 그대로. 문장 수 검사 하나: 실행 1개·5개 노트 × 라벨 담당 1개·3개에서 `resolve` 의 `queryExecutionCount` 증가분이 같다 |
| `src/test/kotlin/…/analysis/infra/persistence/MeetingAnalysisSourceQueryDaoIT.kt` | (신규) | 실험 브랜치 `79bcfafe` 의 것을 가져온다 — 실행 5개 노트와 1개 노트의 `findByNoteId` 문장 수가 같다 |

`SpeakerAssigneeQueryDao` 를 `diarization` 이 아니라 `analysis` 에 두는 이유: 쓰는 쪽이 `AssigneeHandler` 하나이고, 질의가 「담당」이라는 analysis 의 개념(발화별 → 라벨 우선순위)을 담는다. `diarization` 은 지정을 저장하는 쪽이다.

## 순서

### 1. 실행별 변경 수를 한 질의로 (F23)

- 바꾸는 것: `MeetingAnalysisSourceQueryDaoImpl` 의 count 를 `groupBy` 로, `MeetingAnalysisSourceQueryDaoIT` 추가. 실험 브랜치 `79bcfafe` 의 두 파일을 cherry-pick 하듯 옮긴다(커밋 전체는 다른 이슈의 변경을 담고 있어 파일만)
- 검증: `./gradlew test --tests 'com.heymoa.analysis.*'` — 새 IT 는 옮기기 전에 먼저 돌려 빨간 것을 본다
- 되돌리기: 이 커밋만 revert 하면 원상복구

### 2. 담당 풀기 판정 검사를 먼저 늘린다

- 바꾸는 것: `AssigneeHandlerIT` 에 판정 둘(발화별 지정 우선 · 섞이면 라벨)과 문장 수 검사를 추가. 이 시점에는 판정 둘은 초록(지금 코드도 같은 규칙), 문장 수 검사는 **빨강**이어야 한다
- 검증: `./gradlew test --tests 'com.heymoa.analysis.application.AssigneeHandlerIT'`
- 되돌리기: 테스트만이라 해당 없음

### 3. 질의 하나로 바꾼다

- 바꾸는 것: `SpeakerAssigneeQueryDao` + Impl 신규, `AssigneeHandler` 가 그것을 쓰고 `sources` 의존을 뗀다
- 검증: 2 의 검사가 전부 초록. `./gradlew test --tests 'com.heymoa.analysis.*' --tests 'com.heymoa.project.*'` 로 호출자 여섯의 기존 검사도 본다
- 되돌리기: 이 커밋만 revert

## 마지막 관문

3 이 끝난 뒤 `./gradlew spotlessCheck build` 를 한 번 통째로 돌린다. 이어서 `./gradlew clean openapi3` 를 돌려 `build/api-spec/openapi3.yml` 이 `dev` 와 같은지 diff 로 본다 — 계약이 안 바뀌었다는 증거다.

CI 가 PR 에서 같은 검증을 돈다.

## 안 하는 것

- `ProjectKnowledgeQueryDaoImpl` 의 담당 이중 풀이 — [APP-581](https://linear.app/minswon/issue/APP-581)
- 발행 스위퍼의 실행·변경 이중 루프 — 사용자 요청 경로가 아니다
- `proposal_changes(run_id)` 인덱스 — [APP-664](https://linear.app/minswon/issue/APP-664)

---

<!--
규약
- 날짜를 쓰지 않는다. 순서는 이슈 번호가, 시점은 git 과 Linear 가 안다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-663-assignee-n-plus-1/plan.md 에 저장한다.
-->
