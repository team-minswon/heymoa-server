# APP-120 — 회의 상태 머신 재작업 설계 (PAUSED + 시작자 단독 조작권)

날짜: 2026-07-22
이슈: [APP-120](https://linear.app/minswon/issue/APP-120)
계약: `docs/contracts/heymoa-server.v2-draft.openapi.yml` pauseMeeting·resumeMeeting + NoteResponse 확장

## 목표

`MeetingStatus`를 3-상태(IN_PROGRESS/PAUSED/ENDED)로 확장하고, 회의 시작자(최초 녹음 시작 유저)를 저장해
중지/재개/종료·녹음 재시작을 시작자만 조작하게 한다. APP-105 공유 챗봇 게이트와 web 표시가 공유할
ACTIVE 판정 규칙을 확정한다.

## 검토 중 발견 — ACTIVE 판정 규칙 정정 (계약 정정 필요)

노트는 생성 시부터 `meetingStatus=IN_PROGRESS`다 (녹음 여부와 무관). 기획 상태도(§2)는
"시작자가 **녹음 시작** → ACTIVE"이므로, 기존 확정안 `ACTIVE = meetingStatus == IN_PROGRESS`로는
**녹음을 한 번도 시작하지 않은 노트에서 공유 챗봇 쓰기가 열린다** — 기획과 모순.

→ **정정: `ACTIVE = meetingStatus == IN_PROGRESS && meetingStartedBy != null`**
(시작자는 최초 녹음 시작 시 기록되므로 "녹음 시작 후"와 동치. 판정은 서버 도메인 메서드
`Note.isMeetingActive()` 하나로 캡슐화 — APP-105·web 모두 이 결과만 소비)

## 상태·권한 모델

| 조작 | 전제 상태 | 권한 | 위반 응답 |
|---|---|---|---|
| 녹음 시작 (기존 start-transcription) | IN_PROGRESS (PAUSED/ENDED 409) | 최초(시작자 null): 멤버 누구나 → **시작자로 기록**. 이후: **시작자만** | 403 `NOT_MEETING_STARTER` / 409 기존 |
| 중지 `POST /v1/notes/{noteId}/meeting-pause` | IN_PROGRESS && 시작자 존재 | 시작자만 | 403 `NOT_MEETING_STARTER`, 409 `MEETING_NOT_IN_PROGRESS`, ACTIVE 전사 세션 있으면 409 `ACTIVE_TRANSCRIPTION_SESSION`(web이 녹음을 먼저 끊는다 — meeting-end와 동일 관례) |
| 재개 `POST /v1/notes/{noteId}/meeting-resume` | PAUSED | 시작자만 | 403 `NOT_MEETING_STARTER`, 409 `MEETING_NOT_PAUSED` |
| 종료 (기존 meeting-end) | ENDED 아님 (PAUSED에서도 가능) | **시작자 있으면 시작자만**, 시작자 null(녹음 전)이면 멤버 누구나 (빈 노트 정리 허용) | 403 `NOT_MEETING_STARTER`, 기존 409들 |

- `Note.endMeeting()`의 require를 IN_PROGRESS → "ENDED 아님"으로 완화 (PAUSED 종료 허용 — 기획 상태도).
- 모든 조작의 존재/멤버십은 기존 `NoteAccessHandler` 의미론(404 은닉) 유지.

## 데이터 모델 (V11)

`notes`에 `meeting_started_by_user_id VARCHAR(13) NULL` + FK users. 기존 데이터: 전사 세션이 있는
노트는 시작자를 알 수 없음(세션에 유저 없음) → **null 유지** (종료는 멤버 누구나 규칙으로 안전,
프리릴리즈 수용). `MeetingStatus`에 `PAUSED` 추가 — DDL 변경 불필요(VARCHAR(20)).

## 컴포넌트

- **`Note`**: `meetingStartedById: String?` (protected set), `startMeetingBy(userId)`(null이면 기록·있으면 검증),
  `pauseMeeting(userId)` / `resumeMeeting(userId)`(시작자 검증 + 상태 전이), `endMeeting()` 완화,
  `isMeetingActive(): Boolean`, `requireStarter(userId)` — 시작자 검증은 도메인에 둔다 (403 예외 `NotMeetingStarterException`)
- **`PauseMeetingService` / `ResumeMeetingService`** (신규, analysis가 아닌 note 도메인): requireNoteMemberForUpdate →
  도메인 전이. pause는 open 전사 세션 검사(ACTIVE면 409, READY면 interrupt — EndMeetingService 관례)
- **`StartTranscriptionSessionService`**: ENDED 검사 → `meetingStatus != IN_PROGRESS` 409 (`MEETING_NOT_IN_PROGRESS`
  신규 or 기존 MeetingAlreadyEnded 분리 — PAUSED면 `MEETING_NOT_IN_PROGRESS`) + `note.startMeetingBy(userId)` 호출
- **`EndMeetingService`**: 시작자 검증 추가 (시작자 null이면 통과)
- **`NoteResponse`(및 목록 projection)**: `meetingStartedBy {userId, name}` nullable 추가 (users 조인)
- **예외/코드**: `NotMeetingStarterException`→403 `NOT_MEETING_STARTER`, `MeetingNotInProgressException`→409,
  `MeetingNotPausedException`→409 (AppErrorType 추가)

## 계약 정정 (docs — 구현 전 반영)

1. v2-draft ACTIVE 규칙 문구: `meetingStatus == IN_PROGRESS` → `IN_PROGRESS && meetingStartedBy != null` (헤더·pause 설명·공유 챗봇 게이트 설명)
2. v2-draft pauseMeeting 409에 `ACTIVE_TRANSCRIPTION_SESSION` example 추가
3. APP-105 이슈 본문의 ACTIVE 규칙 문구 갱신

## 테스트

- 도메인: 전이 표 전체 (성공/403/409), startMeetingBy 최초 기록·비시작자 거부, isMeetingActive 3분기
- IT: pause(ACTIVE 세션 409 포함)/resume/end 시작자 검증, start의 시작자·PAUSED 게이트
- DocsTest: pauseMeeting/resumeMeeting 성공·403·409 2종·404, 기존 startTranscription·meetingEnd 문서에 403 추가, NoteResponse 필드 추가

## 실행 방식

**subagent-driven-development** — 상태 머신 전이 파급(전사 시작·회의 종료 기존 흐름 수정), 신규 도메인 규칙, DocsTest 다수.
