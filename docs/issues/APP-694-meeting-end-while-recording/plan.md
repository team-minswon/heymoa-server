# 녹음 중 회의 종료 거절 — 구현 순서

- 이슈: [APP-694](https://linear.app/minswon/issue/APP-694)
- spec: docs `docs/app-694/meeting-end-while-recording:projects/_미분류/APP-694/spec.md` @ `35123f3`
- 프로젝트 브랜치: 없음 (프로젝트 없는 이슈)
- APP 브랜치: `feature/app-694/meeting-end-while-recording` ← `dev`
- 병합: APP → `dev` squash, PR 로. CI `spotlessCheck build` 초록 뒤
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | `meeting-end` 에 409 하나가 는다. 기존 응답(200 `NoteResponse`, 409 `MEETING_ALREADY_ENDED`·`MEETING_NOT_STARTED`, 404 셋)은 그대로다. 미러 `contracts/specs/openapi3-server.yml` 은 마감 때 `./gradlew clean openapi3` 결과로 옮긴다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 숫자 근거 없음. 「만료된 READY 가 `IN_PROGRESS` 로 남는다」는 `StartTranscriptionSessionService`(READY 생성과 `startMeetingBy` 가 같은 트랜잭션)·`findActiveStale`(ACTIVE 만)·`InternalTranscriptSyncQueryDao` 주석에서 확인했다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 서비스 호출자는 `AnalysisController.endMeeting` 하나. 테스트는 `EndMeetingServiceIT`·`AnalysisControllerDocsTest` 둘(`git grep EndMeetingService\|meeting-end src/test`). 인수 테스트·STOMP 테스트는 종료 API 를 부르지 않는다. 도메인 `Note.endMeeting` 은 안 바꾸므로 픽스처로 부르는 IT 들은 영향 없다. 마이그레이션 없음 |
| 되돌리기 | 복구 비용은 얼마인가 | 판정 한 줄과 예외 매핑. 스키마·데이터 변경이 없어 revert 한 번이다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문 없음. 만료된 READY 예외는 ② 댓글로 알렸다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/analysis/application/exception/MeetingRecordingException.kt` | (신규) | 형제 `MeetingNotStartedException` 과 같은 자리·모양 |
| `src/main/kotlin/com/heymoa/common/presentation/api/response/AppErrorType.kt` | `MEETING_NOT_STARTED` 등 | `MEETING_RECORDING` 409 추가 |
| `src/main/kotlin/com/heymoa/common/presentation/api/GlobalExceptionHandler.kt` | 예외 → 코드 매핑 | `MeetingRecordingException` 한 줄 |
| `src/main/kotlin/com/heymoa/transcription/application/OpenTranscriptionSessionCleanupHandler.kt` | 열린 세션을 닫는다 | 「살아 있는 열린 세션이 있나」 판정을 더한다. 같은 조회를 쓰는 자리라 여기 둔다 |
| `src/main/kotlin/com/heymoa/analysis/application/EndMeetingService.kt` | `IN_PROGRESS` 도 종료 | 녹음 중이면 거절 |
| `src/test/kotlin/com/heymoa/analysis/application/EndMeetingServiceIT.kt` | 녹음 중 종료가 세션을 닫고 봉인하는 테스트들 | 새 규칙으로 다시 쓴다(아래) |
| `src/test/kotlin/com/heymoa/analysis/presentation/api/AnalysisControllerDocsTest.kt` | 409 둘 문서화 | `MEETING_RECORDING` 추가, 설명 문구 갱신 |

`EndMeetingServiceIT` 에서 바뀌는 것:

- 녹음 중(ACTIVE) 종료가 세션을 닫고 봉인하던 테스트 → 시작자·다른 멤버 모두 거절, 노트·세션 그대로.
- 만료 전 READY → 거절. 만료된 READY → 종료하고 세션을 닫는다.
- 중지(`complete`) 뒤 다른 멤버 종료 → `recordingSeal` `COMPLETE`. 소켓 끊김(`interrupt(CLIENT_DISCONNECTED)`) 뒤 다른 멤버 종료.
- 「첫 녹음 도중 종료해도 소리 표시」「적재된 소리 없으면 표시 안 함」 → 종료가 ACTIVE 를 닫는 길이 없어져 지운다. 같은 표시는 `CloseStaleTranscriptionSessionsServiceIT` 가 워치독 쪽에서 본다.
- 종료 뒤 봉인 정산 두 테스트 → 서비스 호출 대신 `MEETING_ENDED` 로 닫힌 상태를 직접 만든다(배포 전에 남은 행).
- 세션 완료와 종료의 동시 실행 → 결과가 둘로 갈린다: 완료가 먼저면 종료 성공, 종료가 먼저면 `MeetingRecordingException`. 어느 쪽이든 세션은 `COMPLETED` 이고 교착이 없다.
- 「시작자가 아닌 멤버도 종료」 → 중지된 회의로.

## 순서

### 1. 기대 동작 테스트

- 바꾸는 것: `EndMeetingServiceIT`·`AnalysisControllerDocsTest` 를 위 목록대로. 예외 클래스와 `AppErrorType` 항목이 없으면 컴파일이 안 되므로 빈 예외 클래스·enum 항목·매핑만 먼저 둔다.
- 검증: `./gradlew test --tests '*EndMeetingServiceIT' --tests '*AnalysisControllerDocsTest'` — 거절 테스트가 **빨간 것**을 눈으로 본다.
- 되돌리기: revert 한 번.

### 2. 종료 판정

- 바꾸는 것: `OpenTranscriptionSessionCleanupHandler` 판정, `EndMeetingService` 거절.
- 검증: 1 과 같은 명령이 초록.
- 되돌리기: revert 한 번.

## 마지막 관문

PR 을 열기 전에 `./gradlew spotlessCheck build` 를 한 번 통째로 돌린다. CI 도 같은 명령을 돌린다.

## 안 하는 것

- web 종료 버튼 비활성 — APP-695.
- 종료 뒤 봉인 정산 코드 정리 — 배포 전 행이 남아 있다.
- 만료된 READY 를 워치독이 걷게 하기.
