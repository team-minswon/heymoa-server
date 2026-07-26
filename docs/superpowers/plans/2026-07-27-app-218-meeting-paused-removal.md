# 회의 PAUSED 폐기 계획 (APP-218)

설계: [`../specs/2026-07-27-app-218-meeting-paused-removal-design.md`](../specs/2026-07-27-app-218-meeting-paused-removal-design.md)

## 1단계 — 제품 규칙 (docs repo)

계약의 "선수정" 자리다. `openapi3-server.yml`은 생성물이라 여기서 손대지 않는다.

- [ ] `pm/2-product/domain-model.md` — 상태 전이도에서 `PAUSED` 제거, 조작권 문장에서 "중지·재개" 제거
- [ ] `pm/3-screens/user-flows.md` — `ACTIVE --> PAUSED`·`PAUSED --> ACTIVE`·`PAUSED --> ENDED` 전이 제거, 상태별 설명 줄 갱신
- [ ] `pm/3-screens/chatbots.md` — `PAUSED/ENDED` 읽기 전용 규칙에서 `PAUSED` 제거
- [ ] `pm/3-screens/note-detail.md` — 회의 조작 목록을 "시작·중지·재개·종료"에서 "녹음 시작·중지 + 회의 종료"로
- [ ] `pm/4-user-stories/e2-recording-transcription.md` — PAUSED 인수 조건 삭제, 녹음 반복 시나리오로 대체
- [ ] `pm/4-user-stories/e4-shared-chatbot.md` — `PAUSED/ENDED` 게이트에서 `PAUSED` 제거
- [ ] `pm/2-product/open-issues.md`에 이 변경을 기록할지 확인 (알려진 불일치 목록)

## 2단계 — server 코드

- [ ] `note/presentation/api/MeetingController.kt` 삭제 (pause/resume 두 개뿐)
- [ ] `note/application/PauseMeetingService.kt`·`ResumeMeetingService.kt` 삭제
- [ ] `note/application/exception/MeetingNotPausedException.kt` 삭제
- [ ] `common/presentation/api/response/AppErrorType.kt` — `MEETING_NOT_PAUSED` 제거
- [ ] `common/presentation/api/GlobalExceptionHandler.kt` — 해당 매핑 제거
- [ ] `note/domain/Note.kt` — `pauseMeeting`·`resumeMeeting` 삭제, `requireStarter` 남은 호출자 확인
- [ ] `note/domain/MeetingStatus.kt` — `PAUSED` 제거
- [ ] `transcription/application/StartTranscriptionSessionService.kt` — PAUSED 분기 정리
- [ ] `transcription/application/OpenTranscriptionSessionCleanupHandler.kt` — KDoc만 갱신 (시그니처 유지)
- [ ] `AppErrorType.MEETING_NOT_ACTIVE` 문구를 실제 판정에 맞춘다

### 남기는 것 (설계 2항)

- `TranscriptionSessionEndReason.MEETING_PAUSED` — legacy 주석만 추가
- `V12` CHECK 제약 — 과거 행이 그 값을 갖고 있어 그대로 둔다

## 3단계 — 마이그레이션

- [ ] `V16__drop_meeting_paused_status.sql` — `UPDATE notes SET meeting_status='IN_PROGRESS' WHERE meeting_status='PAUSED'`
- [ ] 마이그레이션이 enum 제거와 **같은 배포**에 들어가는지 확인 (Flyway가 기동 전 실행)

## 4단계 — 테스트

- [ ] `note/presentation/api/MeetingControllerDocsTest.kt` 삭제
- [ ] `note/application/PauseMeetingServiceIT.kt`·`ResumeMeetingServiceIT.kt` 삭제
- [ ] `note/domain/NoteTest.kt` — pause/resume 케이스 제거
- [ ] `support/docs/ExposedEnumContractTest.kt` — `MeetingStatus`를 `IN_PROGRESS`·`ENDED`로. `TranscriptionSessionEndReason`은 **그대로**
- [ ] `agentchat/application/RelayNoteSharedChatMessageServiceIT.kt` — PAUSED 게이트 케이스 정리
- [ ] `./gradlew test ktlintCheck` 초록

## 5단계 — 계약 미러

- [ ] `./gradlew openapi3` → `build/api-spec/openapi3.yml`에서 경로 2개가 사라진 것을 확인
- [ ] docs repo `develop/MVP1/contracts/openapi3-server.yml` 갱신
- [ ] docs repo `develop/MVP1/interfaces/api-registry.md` — 경로·operation 수 갱신 + commit SHA 기록
- [ ] docs repo `develop/MVP1/server/README.md` — 모듈 표의 `MeetingController` 링크 제거, `MeetingStatus` enum 목록 갱신

## 6단계 — 배포 전 확인

- [ ] 프로덕션 `SELECT count(*) FROM notes WHERE meeting_status='PAUSED'` 측정·기록
- [ ] docs 미러를 먼저 push한다 (codex [P1] — 미러가 없으면 소비자가 없는 API를 계속 생성한다)
- [ ] **server를 먼저 배포하고 web을 뒤에 올린다.** 설계의 "배포 순서"를 보라 —
      처음 적은 web-first는 틀렸다. 기존 `PAUSED` 노트가 배포 창 내내 교착된다

## 검증 순서

1. `./gradlew test` — 삭제한 테스트 외 전부 통과
2. `./gradlew openapi3` — 생성 스펙에서 `meeting-pause`·`meeting-resume` 부재 확인
3. 로컬 DB에 `PAUSED` 행을 넣고 기동 → `IN_PROGRESS`로 바뀌는지 확인
4. `codex exec review --base dev`
