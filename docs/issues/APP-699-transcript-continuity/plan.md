# 끊김 전후 전사 연속성 — 구현 순서

- 이슈: [APP-699](https://linear.app/minswon/issue/APP-699)
- 이슈 초안: docs `projects/PRO-51-실시간-전사-끊김-복구/docs/issues/` I04 · I05 · I06 · I07(남은 줄)
- 결정: docs `결정.md` D-07 · D-11 · D-12 · D-13 · D-15 · D-17, 줄 표는 `observability.md`
- 프로젝트 브랜치: `pro-51/realtime-transcript-resilience` (610c6b7d = APP-697)
- APP 브랜치: `feature/app-699/transcript-continuity` ← 프로젝트 브랜치
- 병합: APP → 프로젝트 브랜치 로컬 squash (PR 없음)
- 검증: `./gradlew spotlessCheck build`, `./gradlew clean openapi3` → docs 미러, docker 재현기 deploy · kill · mute

## 순서 (각 단계는 기대 동작 테스트를 먼저 쓰고 빨간 것을 본다)

1. **업체 갈래 (D-13, D-17).** `SonioxBranch` 를 직접 도는 `SonioxBranchTest` 를 새로 둔다.
   따라잡기 5 → 3초. LIVE 는 새 스트림이 처음 무엇이든 답했을 때(연결 성공이 아니다).
   재연결 대기 = backoff × [0.5, 1.0). 상태 줄은 바뀔 때만, DEGRADED 가 60초를 넘으면 에피소드당 ERROR 한 줄.
   시계를 주입해 60초를 기다리지 않는다. 목 연결은 finish 의 기다림·시간 초과까지 흉내 낸다.
2. **끊김·밀려남의 마무리 (D-11).** detach 는 S3 flush 와 업체 finish(3초)를 가상 스레드 둘로 병렬.
   supersede 는 S3 를 버리고(새 부착이 다시 보낸다) 업체만 finish — 새 부착의 시작을 막지 않게 스레드로.
   경합에 져 시작도 안 한 부착은 close 만. 부착 끝 줄에 `providerFinishMs`.
3. **드레인 조각 (D-12).** 드레인 중 받은 조각은 S3 로 안 가고 옛 업체 갈래에만. 드레인 시작·끝 줄에
   `flushMs`·`reattachDelayMs`·`providerFinishMs`(최대).
4. **전사 공백 표 (D-15).** `transcript_gaps`(세션 FK, ON DELETE CASCADE). 자리 셋:
   `TRIM`(갈래가 버린 줄, 재연결 시도마다 한 번 알림), `NOT_SENT`(밀린 조각이라 업체로 안 간 것),
   `UNANSWERED`(버린 스트림이 답하지 않은 [마지막 응답, 마지막 보냄]). 이어진 구간은 한 행을 늘린다.
   부착이 메모리에 모았다가 리스 갱신(5초)과 부착 끝에 쓴다. 줄마다 `전사 공백 기록` INFO.
   노트 전사 조회에 `transcriptGaps` 로 싣고 발화가 덮는 부분을 뺀다. `AudioGaps` 주석에 예외.
   마이그레이션 IT, `clean openapi3` → docs 미러.
5. **지표.** `transcription.session.duration` 이 부착 길이를 잰다 — 세션 시작부터로 고친다.

## 안 하는 것

- 새 부착 첫 발화 저장 3초 미루기, 응답 감시 15초·keepalive 값, 구멍 채우기·재전사
