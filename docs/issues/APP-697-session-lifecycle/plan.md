# 끊긴 전사 세션의 수명 정책 — 구현 순서

- 이슈: [APP-697](https://linear.app/minswon/issue/APP-697)
- 이슈 초안: docs `projects/PRO-51-실시간-전사-끊김-복구/docs/issues/` I02 · I03 · I07(server 몫) · I08
- 결정: docs `결정.md` D-10 · D-14 · D-16 · D-17 · D-25, 줄 표는 `observability.md`
- 프로젝트 브랜치: `pro-51/realtime-transcript-resilience` (7646fd95 = APP-696)
- APP 브랜치: `feature/app-697/session-lifecycle` ← 프로젝트 브랜치
- 병합: APP → 프로젝트 브랜치 로컬 squash (PR 없음)
- 검증: `./gradlew spotlessCheck build`, `npx --yes @asyncapi/cli validate asyncapi.yml`

## 순서 (각 단계는 기대 동작 테스트를 먼저 쓰고 빨간 것을 본다)

1. **회의 종료 판정 (D-10).** `OpenTranscriptionSessionCleanupHandler.isRecording` 을
   `(READY && !만료) || (ACTIVE && 리스를 쥠)` 으로. 판정 INFO 한 줄.
   `TranscriptionSession.acceptsLateUtterance` 는 ACTIVE 만. 거절은 `PersistTranscriptSegmentHandler` 가 ERROR.
   `TranscriptionStreamHandler.stop` 은 끝난 뒤에 맵에서 뺀다 — 그동안 `renewLeases` 가 리스를 민다.
   - 검사: READY 직후 종료 409 · 리스가 식은 뒤 종료 허용 · 종료 뒤 발화 거절 · stop 중 리스 갱신
2. **거절 이유 가르기.** STOMP `error` 에 선택 필드 `reason`(코드는 그대로 `SESSION_NOT_CONNECTABLE`).
   회의가 끝나 거절·접힘이면 `MEETING_ENDED`. web 은 `z.object` 라 모르는 필드를 흘린다.
   REST 시작의 409 는 녹음자 기기 리스가 식은 경우를 `RECORDER_DISCONNECTED` 로 가른다(화면 문구가 다르다).
3. **abandon-after 300 → 60초 (D-14).** yml·KDoc·asyncapi 의 5분 전제. 워치독 주기 코드 기본값을 yml(30초)과 맞춘다.
4. **같은 탭 새 시작 (D-16).** 시작 요청 본문(선택) `clientInstanceId`(≤64자). 열린 ACTIVE 세션의
   `ownerClientId` 와 같으면 리스가 살아도 곧바로 닫고 새로 연다. 다른 탭 + 산 리스는 409 그대로.
   `clean openapi3` → docs 미러. 200(같은 사람의 READY 재사용)도 계약에 싣는다.
5. **새 세션 원점 (D-25).** `HEARTBEAT_TIMEOUT` 으로 닫힌 세션의 회의 축 길이를
   `max(캡처 길이, 시작 → min(종료, 리스 끝))` 로 센다 — 끊긴 뒤 리스가 식을 때까지는 녹음 중이어야 했던 시간이다.
   `MeetingAxis.sessionLengthMs`·`sumEndedDurationMs`(SQL)·`NoteQueryDaoImpl`·`recordedDurationMsAt` 이 같은 규칙.
   `AudioGaps` 는 그 꼬리를 UPLOAD(화면에서 LOST)로 유도한다. 정상 stop 은 그대로 PAUSE.
6. **로그 (D-17, observability 표).** 부착·부착 끝·워치독·회의 종료 판정·못 쓴 발화 ERROR·TRUNCATED WARN.
   connect 헤더 `reconnectReason`·`disconnectedMs`·`pendingChunks` 를 검증해 부착 줄에 싣고 asyncapi 에 적는다.
7. **APP-696 잔여.** `fold` 의 지표 사유를 실제 종료 사유로. `전사 세션 완료` 의 `durationMs` 를 `heldMs` 로.
   `CLIENT_DISCONNECTED` 는 생산처가 이미 없다 — 옛 행 때문에 enum 은 둔다.

## 안 하는 것

- 업체 finish(S1)·드레인 조각·`providerFinishMs` — I04
- 전사 공백 표 — I06/I13
- 첫 프레임 캡처 좌표로 원점을 다시 잡는 2단계(분석/06)
