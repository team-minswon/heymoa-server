# 전사 세션 상태 전이 — 잠그기 전에 엔티티를 올리지 않는다

- 이슈: [APP-666](https://linear.app/minswon/issue/APP-666)
- spec: docs `origin/docs/app-666/transcription-session-state:projects/_미분류/APP-666/spec.md` @ `3f3477c`
- 프로젝트 브랜치: 없음
- APP 브랜치: `fix/app-666/transcription-session-state` ← `dev`
- 병합: APP → `dev` 를 PR 로, squash
- 검증: `./gradlew spotlessCheck build`

**이 구현은 실험 브랜치 `실험/동시성-감사` 에서 먼저 만들어졌다.** 감사에서 찾은 것을 실험으로 고쳐 보고, 그중 운영에 필요한 것만 이슈로 올린 것이라 plan 이 구현보다 뒤에 온다. 커밋은 그 브랜치의 `aed39393` 을 새 `dev` 위로 cherry-pick 한 것이고 충돌은 없었다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **어긋나지 않는다.** 컨트롤러와 DTO 를 안 건드린다. WebSocket 계약도 해당 없다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | **인터리빙은 검사로 재현했다.** 네 검사가 수정 전 빨간 것을 확인했고 실패 메시지가 spec 이 적은 증상과 같다(`expected: COMPLETED but was: INTERRUPTED` 등). 교착은 재현 못 했다 — Hibernate 가 `FOR NO KEY UPDATE` 를 내 자식 INSERT 와 안 물리고, 창이 turn INSERT flush 직전뿐이라 결정적으로 열 자리가 없다. 잠금 순서를 관찰하는 검사로 대신했고 그 사실을 여기 적는다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | **투영으로 바꾼 조회의 호출자를 전수 확인했다** — 워치독 하나, 생명주기 넷(`activate` 포함, spec 범위 밖이었지만 같은 모양이라 함께). 마이그레이션 없음. 단위 검사의 목을 새 시그니처로 바꿨다. 새 `dev`(APP-662·663·664)와 겹치는 파일 0 |
| 되돌리기 | 복구 비용은 얼마인가 | **커밋 revert 하나.** 스키마·데이터 무변경. 이미 뒤집힌 과거 행은 복구하지 않는다(원래 값을 알 근거가 없다) |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문 없음 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `transcription/application/dto/TranscriptionSessionRef.kt` | (신규) | `(sessionId, noteId)` 투영 |
| `transcription/infra/persistence/TranscriptionSessionJpaRepository.kt` | `findActiveStale` 이 엔티티를 준다 | 투영으로. `findNoteIdById` 와 조건부 `touchChunk` 추가 |
| `transcription/application/CloseStaleTranscriptionSessionsService.kt` | 엔티티 목록을 띄우고 잠근다 | ref 로 잠근다 |
| `transcription/application/TranscriptionSessionLifecycleHandler.kt` | `findById` 스냅샷으로 noteId 를 얻는다 | `findNoteIdById`. `touchChunk` 는 조건부 UPDATE 호출 |
| `transcription/application/TranscriptionStreamHandler.kt` | keepalive 가 락을 먼저 잡는다 | 재연결 플래그를 락 밖에서 먼저 본다 |
| `transcription/domain/TranscriptSegment.kt` | — | `@DynamicUpdate` |
| `diarization/application/ReceiveDiarizationResultHandler.kt` | 잡을 먼저 잠근다 | noteId 를 읽고 노트 → 잡 순서로 |
| `diarization/infra/persistence/DiarizationJpaRepositories.kt` | `recordMerged`·`recordSubmitted` 가 엔티티 갱신 | owner·stage 를 WHERE 에 건 조건부 UPDATE |
| `diarization/application/AssembleDiarizationJobService.kt` | 기록 실패를 모른다 | 0행이면 제출을 건너뛴다 |
| `src/test/kotlin/com/heymoa/support/concurrent/CommitBehind.kt` | (신규) | 잠긴 행 뒤에 작업을 줄 세우는 검사 헬퍼 |

## 순서

이미 한 커밋으로 들어와 있다. 리뷰는 아래 순서로 읽으면 된다.

### 1. 투영으로 바꾸고 잠금 뒤 값을 믿게 한다

- 바꾸는 것: 리포지토리 둘, 워치독, 생명주기 넷
- 검증: `./gradlew test --tests 'com.heymoa.transcription.*'`
- 되돌리기: 이 변경만 되돌리면 원상복구

### 2. 화자 분리의 잠금 순서와 lease 가드

- 바꾸는 것: 결과 수신, 잡 상태 기록 둘, 조립 서비스
- 검증: `./gradlew test --tests 'com.heymoa.diarization.*'`

### 3. keepalive 와 `@DynamicUpdate`

- 바꾸는 것: 스트림 핸들러 한 줄, 엔티티 한 줄
- 검증: `./gradlew test --tests 'com.heymoa.transcription.*'`

## 마지막 관문

`./gradlew spotlessCheck build` — 통과했다(1,673건 0 실패). CI 가 PR 에서 같은 검증을 돈다.

## 안 하는 것

- 전사 조회의 발화 이중 로드 — 감사 F19, 별도
- 조립 중 lease heartbeat — 스레드가 하나 더 든다

---

<!--
규약
- 날짜를 쓰지 않는다.
- 상태·진행률을 쓰지 않는다.
- 설계 근거를 다시 쓰지 않는다. spec 을 가리킨다.
- 이 파일은 작업 레포의 docs/issues/APP-666-transcription-session-state/plan.md 에 저장한다.
-->
