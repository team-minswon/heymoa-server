# 회의 삭제와 영향 그룹 재연결 구현 순서

- 이슈: [APP-1251](https://linear.app/minswon/issue/APP-1251)
- spec: docs `origin/docs/app-1251/unrestricted-note-deletion:projects/PRO-48-명제·관계-온톨로지와-AI-workflow-품질-고도화/spec/APP-1251/spec.md` @ `c2dd8ab638209de3b9aae89e0a60d65cb3620b31`
- 프로젝트 브랜치: 기존 APP 작업 기반 유지, 병합은 이번 승인 범위 밖
- APP 브랜치: `feature/app-1251-unrestricted-note-deletion` ← `dev`
- 병합: 이번에는 하지 않음
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 확인 | 결과 |
|---|---|---|
| 계약 | NoteController, InternalMeetingAnalysisController, MeetingAnalysisCallbackController | 기존 DELETE204 및 내부 raw claim-check GET/POST callback 관례 유지 |
| 실측 | 기존 삭제 회귀·전체 build | 기존 삭제 회귀와 전용 그룹/API·추가삭제/일반결과 대체 회귀 통과, 최종 전체 build 확인 |
| 경계 | EndedMeetingQueryDao·ProjectMeetingLinksHandler·ReadMeetingAgendaLinksHandler·입력 삭제 cleanup | 요청 kind 분리, 그룹 범위 overlay, 단일 source 축약 제거와 전용 사본 정리, 후속별 일반 관계/요약 성공 대체 |
| 되돌리기 | 삭제 transaction과 outbox | DB 실패는 함께 rollback, 삭제 원문 복구 불가, 새 발행은 AI 소비자 준비 뒤 활성화 |
| 사용자 결정 | 승인된 범위와 AI 담당 DTO 합의 | 명제 선별/승계 재판정 없이 생존 선행·후속 그룹, 엄격 시간, 요청 전체 원자 적용 |

## 건드리는 것

| 파일·경계 | 현재 | 변경 |
|---|---|---|
| DeleteNoteService·note 삭제 포트 | 삭제 cleanup과 NOTE_DELETED | 삭제 전에 그룹 입력·전용 outbox 캡처 |
| MeetingAnalysisRequest·JPA Repository | 일반 분석 요청 | 내부 kind로 전용 요청 분리, 일반 latest/retry/expiry에서 제외 |
| project 재연결 Handler·DTO | 없음 | 그룹 구성·현재 사실 읽기·inputVersion 검증·결과 범위 검증·조회 overlay |
| 내부 Controller·직렬화 어댑터 | 일반 분석 전용 | 전용 GET/POST 및 기존 오류 관례·보안 |
| ReadMeetingAgendaLinksHandler | source별 singleOrNull | 다중 간선 유지, 전용 성공 결과 우선 |
| MeetingInputNoteDeletionCleanup | 일반 priorNotes 사본 제거 | 전용 meetings 사본도 무효화·물리 정리, 수락된 다른 생존 연결 보존과 내부 기준 회의 재지정 |
| 테스트·DocsTest | 삭제 기본 경계 | fan-in/out·그룹/시간·no-op·stale/중복/빈성공·승계/일반결과 보존 |

## 순서

### 1. 기존 삭제 보강 마무리

- 기존 staged4파일을 보존한다. 삭제와 오디오 늦은 쓰기/프로젝트 제안 보존 회귀를 확인한다.
- 검증: 마지막 `./gradlew spotlessCheck build` 성공 결과와 변경 diff 대조.
- 되돌리기: 기존 커밋 단위 revert 가능, 이미 삭제한 원문은 복구 불가.

### 2. 전용 요청·그룹 입력·SQS 발행

- 기존 저장소 kind와 일반 조회 격리, 삭제 전 그룹 캡처, 생존 사실/판 지문, 전용 outbox dispatcher를 추가한다.
- 전용 입력·결과 DTO 예제를 AI에 공유한다.
- 검증: core 그룹 단위 테스트 및 실제 DB 삭제/no-op/일반 flow 격리 검사.
- 되돌리기: 발행을 중지한 뒤 코드 revert, 추가 kind 열은 호환 유지.

### 3. 전용 API·결과 반영

- GET 현재 입력 검증, POST 전체 그룹/시간/명제판/안건 ID/중복 검증, 범위별 조회 overlay를 추가한다.
- 새안건 생성·요약·승계 변경은 호출하지 않는다. 실패를 빈 성공으로 저장하지 않는다.
- 검증: 실제 DB 재연결·추가 삭제/편집·중복·실패/빈성공, 전용 HTTP DocsTest.

## 마지막 관문

`./gradlew clean openapi3`와 `./gradlew spotlessCheck build`를 변경 완료 후 실행한다. 생성 REST 계약과 server-ai 이벤트 경계를 docs의 같은 전용 흐름에 반영한다. AI 소비자 라우팅과 공동 통신 검증을 확인한 뒤 최신 사용자 마감 지시에 따라 공동 docs를 먼저 병합하고 Server PR 병합·이슈 종료·작업 폴더 정리를 진행한다. 운영 배포는 제외한다.

## 안 하는 것

전건 분석·프로젝트 요약 생성·승계 재판정·일반 분석 flag·새 큐/operation 원장·추가 이슈·모델 판단·Web WT 편집.

## 구현 중 확인한 경계

- 수락 전 입력 지문을 대조한다. 수락 후 다른 후보의 변경으로 생존 연결을 지우지 않는다. 추가 삭제는 사본과 삭제 끝점만 정리한다.
- 하나의 후속에 새 일반 RELATIONS가 성공하면 그 source만 대체한다. SUMMARY 안건 연결 성공은 안건만 대체하며 정상 빈 결과도 적용한다. 다른 후속과 일반 분석 대기·실패 중인 연결은 보존한다.
- 잠금 뒤 기존 JPA 안건·소속을 실제로 다시 읽어 이전 캐시로 입력을 고정하지 않는다. 일반 분석의 단일 previous에는 다중 간선 중 하나를 임의로 넣지 않는다.
- 화자 라벨 담당이 실제 한 사람으로 풀리면 승계 할 일과 이력에 그 사람 ID를 유지한다. 미해결 회의 라벨 출처만 제거한다.

- 최종 리뷰 보강: 관계 덧붙이기도 프로젝트→회의 잠금 순서를 따르며, 삭제된 전사 부착은 재개 때 버퍼를 폐기한다. 삭제 후 새 RELATIONS 성공만 기존 SUMMARY의 안건 연결을 대체하고, 일반 SUMMARY 우선 관례와 기존 조회 범위를 유지한다. POST404 문서도 실제 오류와 맞춘다.
- 무효화된 주 분석은 대기 상한 없이 종료 상태로 읽되 성공 SUMMARY는 보존한다. 후속 분석 입력도 같은 수락 안건 연결을 읽기 포트로 재사용하며, 기존 단일 previous 계약에서는 다중 선행을 임의 선택하지 않는다.
