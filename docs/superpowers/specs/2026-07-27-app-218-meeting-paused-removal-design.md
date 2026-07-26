# 회의 PAUSED 상태 폐기 설계 (APP-218)

## 배경

회의에는 지금 두 개의 "멈춤"이 있다.

| | 녹음 중지 (전사 세션) | 회의 중지 (`PAUSED`) |
|---|---|---|
| 무엇이 멈추나 | 전사 스트림 | 전사 스트림 |
| 공유 챗봇 | **계속 쓸 수 있다** | 닫힌다 |
| 되돌리기 | 독의 버튼을 다시 누른다 | `meeting-resume` 후 독을 다시 누른다 |

**실질적 차이는 공유 챗봇 하나다.** 그 하나를 위해 노트에 상태 축을 하나 더 얹었다.

원래 의도는 docs repo `pm/3-screens/user-flows.md`의 `ACTIVE --> PAUSED: 중지 (쉬는 시간)` —
쉬는 시간용이었다. 실제로는 쉬는 시간에 녹음만 끄면 충분하고, 챗봇까지 닫히는 것은
"방금 나온 얘기 정리해 줘"를 막아 오히려 방해가 된다.

사용자 제보가 이 판단의 근거다. *"의도한 건 녹음을 시작하고 중지하고였는데, 겹치는 기능이
생긴 건가? 심지어 따로 노는 것 같다."* — 기능이 안 읽히는 것이 아니라 **축이 하나 더 있는 것**이
문제다.

## 목표

- 회의 생명주기를 `IN_PROGRESS → ENDED` 두 상태로 줄인다.
- "멈춤"의 단일 창구를 레코더 독(전사 세션)으로 확정한다.
- 계약(`openapi3-server.yml`)과 제품 문서(docs repo `pm/`)에서 `PAUSED`를 걷어낸다.
- 기존 데이터를 잃지 않는다 — 갇힌 노트도, 지워진 이력도 남기지 않는다.

## 제외 범위

- 전사 REST 2개(`POST .../transcription-sessions`, `GET /v1/transcription-sessions/{id}`) 제거.
  **WebSocket만으로 대체할 수 없다** — 아래 "왜 전사 REST는 남나" 참조.
- `end-meeting` 제거. 요약 분석의 유일한 트리거다.
- side 뷰에 회의 조작이 없는 문제 (APP-220).
- 종료된 회의에서 레코더 독이 살아 있는 문제 (APP-214).
- web UI·목·디자인 (APP-219).

## 핵심 결정

### 1. `MeetingStatus.PAUSED`는 제거하고, 백필은 필수다

`Note.meetingStatus`는 `@Enumerated(EnumType.STRING)`이고 컬럼은 `VARCHAR(20)`이다
(`V3__meeting_end_analysis_jobs.sql`). **CHECK 제약이 없다** — 값 목록을 강제하는 것은
Kotlin enum 뿐이다.

그래서 enum 상수를 지우면 두 가지가 동시에 깨진다.

1. `meeting_status = 'PAUSED'`인 행을 읽는 순간 Hibernate가 던진다
2. 그 노트는 전사 시작도(`MEETING_NOT_IN_PROGRESS`) 재개도(API 없음) 못 하는 **영구 교착**이 된다

따라서 **enum 제거와 백필은 한 배포에 묶여야** 한다. Flyway가 애플리케이션 기동 전에 돌므로
`V16` 마이그레이션이 이 순서를 보장한다.

```sql
UPDATE notes SET meeting_status = 'IN_PROGRESS' WHERE meeting_status = 'PAUSED';
```

`IN_PROGRESS`로 되돌리는 이유는 `PAUSED`가 "아직 안 끝난 회의"이기 때문이다. `ENDED`로 보내면
요약이 없는 채로 종료된 노트가 생겨 사용자가 잃는 것이 더 크다.

단일 EC2에 docker 재기동 방식이라 구 코드와 신 코드가 겹치는 창이 없다 — 마이그레이션 후
구 코드가 `PAUSED`를 다시 쓸 가능성은 배포 방식상 존재하지 않는다.

### 2. `TranscriptionSessionEndReason.MEETING_PAUSED`는 **남긴다**

**이슈 본문의 할 일과 다르다.** 조사하며 바꾼 결정이라 근거를 남긴다.

`end_reason`도 `@Enumerated(EnumType.STRING)`이고, `transcription_sessions`에는
`MEETING_PAUSED`를 포함한 CHECK 제약이 있다(`V12__add_meeting_paused_end_reason.sql`).
과거에 회의를 중지해 끊긴 세션 행들이 이 값을 갖고 있다.

이 값을 지우면 선택지는 둘뿐이고 **둘 다 나쁘다**.

- 행을 다른 사유로 덮어쓴다 → 이력이 거짓이 된다. `MEETING_ENDED`도 `INTERNAL_ERROR`도
  실제로 일어난 일이 아니다
- 행을 지운다 → 전사 세션 이력에 구멍이 난다

그래서 **새로 생산되지 않는 legacy 값으로 남긴다.** 계약에도 남는다 — 과거 세션을 조회하면
여전히 이 값이 나오므로, 계약에서 빼면 그쪽이 거짓말이 된다.

`ExposedEnumContractTest`의 목록은 그대로 두고, enum에 주석으로 legacy임을 밝힌다.

### 3. `OpenTranscriptionSessionCleanupHandler`는 시그니처를 유지한다

`PauseMeetingService`가 사라지면 호출자가 `EndMeetingService` 하나로 줄고, `endReason`
인자는 사실상 `MEETING_ENDED` 고정이 된다.

그래도 인자를 남긴다. 지우면 handler·호출부·테스트 셋을 고쳐야 하는데, 얻는 것은 인자 하나다.
KDoc의 "회의 종료·중지 전"만 현재에 맞게 고친다.

### 4. `MEETING_NOT_ACTIVE` 문구를 실제 판정에 맞춘다

지금: `"녹음 중에만 공유 챗봇을 사용할 수 있습니다."`
실제 판정: `Note.isMeetingActive()` = `IN_PROGRESS && meetingStartedById != null`

**녹음 중이 아니어도 통과한다.** 녹음을 멈춘 뒤에도 공유 챗봇은 열려 있고, 그것이 의도한
동작이다. 문구만 사실과 어긋나 있어 이번에 고친다.

### 왜 전사 REST는 남나

"녹음이 WebSocket이면 REST는 필요 없지 않나"가 자연스러운 질문이라 근거를 적어 둔다.
녹음은 셋을 다 쓴다.

```
POST /v1/notes/{noteId}/transcription-sessions   REST — sessionId 발급
  ↓
STOMP /ws/transcriptions                          connect / audio / commit / stop
  ↓
GET  /v1/transcription-sessions/{sessionId}       REST — 3초 폴링으로 상태 대조
```

세션 생성 REST에서만 일어나는 일이 넷이다.

- `Note.startMeetingBy()` — **시작자를 기록하는 유일한 지점**. `NOT_MEETING_STARTER` 403의 근거
- 회의 상태 검사 (`ENDED` 거절)
- 중복 세션 거절 (`ACTIVE_TRANSCRIPTION_SESSION`)
- WebSocket이 붙을 `sessionId` 발급 — WS는 이 값을 받아야 연결된다

폴링 GET도 실사용이다. 서버가 세션을 끊었을 때(STT 오류 등) WS가 이미 닫혀 있으면
web이 그 사실을 알 경로가 이것뿐이다.

## 상태 전이

```mermaid
stateDiagram-v2
    [*] --> IN_PROGRESS: 노트 생성
    IN_PROGRESS --> IN_PROGRESS: 녹음 시작·중지 (전사 세션 N개)
    IN_PROGRESS --> ENDED: 회의 종료 → 요약 분석
    ENDED --> [*]
```

`PAUSED`가 빠지면서 노트 상태는 "요약이 생성됐나"만 구분하게 된다. 녹음 중인지는
전사 세션이 답한다 — 책임이 갈라진다.

## 순서

계약의 원본이 코드라서, "계약 먼저"가 openapi를 손으로 고치는 것을 뜻하지 않는다.
docs repo `develop/MVP1/interfaces/api-registry.md`가 `openapi3-server.yml`을
**빌드 생성물 미러**로 못박고 있다 — 손으로 고치면 다음 생성에서 덮인다.

계약의 "선수정" 자리는 **제품 규칙 문서(`pm/`)**다.

```
① docs repo pm/ 갱신 (제품 규칙)
② server 코드 제거 + V16 백필
③ ./gradlew openapi3
④ docs repo contracts/openapi3-server.yml 미러 갱신 + api-registry에 SHA 기록
⑤ web 사본 → pnpm orval        (APP-219)
⑥ mvp.pen                        (APP-219)
```

구현 순서: APP-218 → APP-219 (web이 orval을 돌리려면 계약이 먼저 나와야 한다).

### 배포 순서는 **server가 먼저다**

처음에는 "web 먼저"로 적었는데 **틀렸다.** codex 리뷰(APP-219)가 짚었다 — 두 창을 비교하면
server-first가 명확히 덜 해롭다.

| | web 먼저 | **server 먼저** |
|---|---|---|
| 기존 `PAUSED` 노트 | **교착된다.** 새 web은 `ENDED`가 아닌 값을 전부 `active`로 접어 공유 챗·녹음 UI를 여는데, 구 server가 둘 다 거절하고 재개 버튼은 이미 사라졌다 | **즉시 풀린다.** V16이 `IN_PROGRESS`로 되돌린다 |
| 새 `PAUSED` 행 | 구 web 탭이 남아 있으면 계속 생길 수 있다 | 경로가 404라 **생길 수 없다** |
| 구 web의 손해 | — | 중지 버튼이 404 토스트 하나. 녹음·챗·종료는 전부 정상 |

구 web이 잃는 것은 **눌러도 토스트만 뜨는 버튼 하나**이고, 그것도 이번에 없애려던 버튼이다.
반면 web-first는 진행 중이던 회의를 배포 창 내내 못 쓰게 만든다.

따라서 **docs 미러 push → server 배포 → web 배포** 순이다.

## 검증

- `ExposedEnumContractTest`가 `MeetingStatus`를 `IN_PROGRESS`·`ENDED`로 못박는다
- `MeetingControllerDocsTest` 삭제, 생성 OpenAPI에서 경로 2개가 사라지는 것을 확인한다
- 백필 마이그레이션은 `PAUSED` 행을 넣고 기동시켜 `IN_PROGRESS`가 되는지 확인한다
- 배포 전 프로덕션에서 `SELECT count(*) FROM notes WHERE meeting_status = 'PAUSED'`를 세어
  기록한다 — 0이어도 기록한다(백필이 무해했음의 근거)
