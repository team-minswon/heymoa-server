# 실시간 전사 패키지 책임 분리 구현 순서

- 이슈: [APP-747](https://linear.app/minswon/issue/APP-747)
- spec: docs `origin/docs/app-747/code-cleanup:projects/PRO-51-실시간-전사-끊김-복구/spec/APP-747/spec.md` @ `2852b03`
- 프로젝트 브랜치: 없음
- APP 브랜치: `refactor/app-747/code-cleanup` ← `dev`
- 병합: 메인 세션이 저장소별로 합친다. 이 plan 은 server 전사 패키지 몫만 다룬다(채팅·note/ws·커밋 뒤 실행 헬퍼는 다른 작업자)
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 옮기는 코드는 STOMP 이벤트(`TranscriptionStreamEvent`)·노트 토픽 이벤트·메트릭 이름·로그 문구를 그대로 낸다. 토큰 타입을 도메인으로 옮겨도 발화 행의 `tokens` JSON 은 같은 프로퍼티로 직렬화된다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 줄 수는 검토가 스크립트로 셌다. 틀린 주석 둘은 코드로 확인했다 — `DurableAudioWriter.enqueue` 는 들어온 것을 버리고 WARN 뒤 reattach 하고, `drainAll` 의 시한은 넘김 몫(`handoverAttach + handoverCap`)이 끝점 대기 대신 들어가 최대 37초다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 넘김 UPDATE 열 개의 호출자는 `TranscriptionStreamHandler` 하나, 시험은 `TranscriptionStreamHandlerTest`(목 77곳)와 `TranscriptionSessionLifecycleHandlerIT`. 잠금 순서 호출자는 LifecycleHandler 넷·`PersistTranscriptSegmentHandler`·`CloseStale…`·`SettleTimedOut…`. 토큰 타입은 main 다섯 파일·test 여섯 파일. 마이그레이션 없음 |
| 되돌리기 | 복구 비용은 얼마인가 | 브랜치 squash 하나의 revert. 스키마·계약을 안 바꾸므로 되돌릴 수 없는 지점이 없다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문 없음. 끝내는 길 일곱은 합치지 않고 공통 세 단계만 묶는다(spec 「검토한 다른 안」) |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `transcription/application/TranscriptionStreamHandler.kt` | 부착 조율 + 내부 클래스 `Attachment` + `TranscriptionWaits` | 부착 조율과 끝내는 길만. 공통 세 단계는 `windDown` |
| `transcription/application/TranscriptionWaits.kt` | (신규) | 기다림 상한과 주기. 드레인 시한 주석을 코드대로 고친다 |
| `transcription/application/TranscriptionAttachment.kt` | (신규) | 부착 하나: 끝내는 표시, 업체 갈래 콜백을 나눠 주는 자리 |
| `transcription/application/ChunkRouter.kt` | (신규) | 조각 받기·중복 거르기·업체 몫 가르기·캡처 원점·쉬던 부착의 주인 재확인 대기. `held` 모니터 하나 |
| `transcription/application/UtteranceWriter.kt` | (신규) | 발화 누적·저장·밀린 줄·화면 송출. 부르는 쪽이 `branch.lock` 을 쥔다 |
| `transcription/application/HandoverSender.kt` | (신규) | 겹쳐서 넘기는 옛 부착 쪽 상태와 자르기 |
| `transcription/application/HandoverReceiver.kt` | (신규) | 넘겨받는 새 부착 쪽 든 토큰·이음매·지키는 스레드 |
| `transcription/application/TranscriptionHandoverHandler.kt` | (신규) | 세션 행의 넘김 열 UPDATE·조회. LifecycleHandler 에서 옮긴다 |
| `transcription/application/NoteSessionLock.kt` | (신규) | `회의 → 세션` 잠금 순서 헬퍼 |
| `transcription/application/TranscriptionSessionLifecycleHandler.kt` | 세션 트랜잭션 + 넘김 열 개 | 세션 트랜잭션만. 잠금은 헬퍼 |
| `transcription/application/PersistTranscriptSegmentHandler.kt`, `CloseStale…Service.kt`, `SettleTimedOut…Handler.kt` | 잠금 셋을 손으로 | 헬퍼 |
| `transcription/domain/TranscriptToken.kt` | (신규) | 업체 토큰을 도메인 타입으로. `UtteranceAccumulator`·`HandoverSplice` 가 infra 를 import 하지 않는다 |
| `transcription/infra/soniox/*` | `SonioxRealtimeTranscriptionEvent.Token` | 도메인 `TranscriptToken` 을 낸다 |
| `transcription/domain/MeetingAxis.kt` | 테스트만 쓰는 `toCaptureSamples` | 지운다(테스트도) |
| `transcription/infra/TranscriptionProperties.kt` | `bufferLimit` 주석이 틀림 | 코드대로 |
| 패키지 전체 주석 | 이슈·결정 번호, 경위, 굵게 | 불변식만 |
| `src/test/.../transcription/**` | | 옮긴 이름에 맞춰 import·목 배선만 |

## 순서

### 1. 틀린 주석 둘과 `TranscriptionWaits` 파일 분리

- 바꾸는 것: `TranscriptionProperties.bufferLimit`, `TranscriptionWaits.drainEndpoint` 주석. `TranscriptionWaits` 를 제 파일로
- 검증: `./gradlew test --tests '*TranscriptionStreamHandlerTest*'`
- 되돌리기: revert 하나

### 2. 넘김 DB 핸들러와 잠금 순서 헬퍼

- 바꾸는 것: `TranscriptionHandoverHandler` 로 넘김 열 개 이동, 시험 목 배선. `lockNoteThenSession` 을 일곱 곳에
- 검증: `./gradlew test --tests '*TranscriptionStreamHandlerTest*' --tests '*TranscriptionSessionLifecycleHandler*' --tests '*PersistTranscriptSegmentHandlerIT*' --tests '*CloseStaleTranscriptionSessions*'`
- 되돌리기: revert 하나

### 3. handler 안 작은 헬퍼

- 바꾸는 것: 리스 갱신 예외면 HELD, 경과 ms, 끝내는 길 공통 세 단계 `windDown`
- 검증: handler 시험
- 되돌리기: revert 하나

### 4. `Attachment` 를 최상위 파일로

- 바꾸는 것: 순수 이동. 핸들러 의존은 묶음 하나와 콜백으로 넘긴다
- 검증: handler 시험
- 되돌리기: revert 하나

### 5. `ChunkRouter`·`UtteranceWriter` 떼기

- 바꾸는 것: 라우팅·원점·주인 재확인을 한 클래스(같은 `held` 모니터), 발화 쪽을 한 클래스(`branch.lock` 규율 유지)
- 검증: handler 시험
- 되돌리기: revert 하나

### 6. 넘김 보내는 쪽·받는 쪽 떼기

- 바꾸는 것: `Outgoing`+자르기+handler 의 넘기기 절차 → `HandoverSender`, `Incoming`+지키는 스레드 → `HandoverReceiver`
- 검증: handler 시험(「두 스트림 겹치기는」 묶음), `HandoverSpliceTest`
- 되돌리기: revert 하나

### 7. 도메인 토큰 타입

- 바꾸는 것: `TranscriptToken` 신설, infra·도메인·시험 import
- 검증: `./gradlew test --tests '*transcription*'`
- 되돌리기: revert 하나

### 8. `MeetingAxis.toCaptureSamples` 정리와 패키지 주석

- 바꾸는 것: 테스트만 쓰는 함수 삭제, 패키지 전체 주석 정리
- 검증: 마지막 관문
- 되돌리기: revert 하나

## 마지막 관문

8 뒤에 `./gradlew spotlessCheck build` 전문을 한 번 돌린다. CI 는 테스트를 안 돌리므로 이것이 유일한 테스트다.

## 안 하는 것

- `lastChunkAt` 호환, `requireSessionOwner` 의 null 허용 삭제 — 운영 DB 확인 뒤
- 발화 저장이 `branch.lock` 을 쥔 채 DB 를 부르는 구조 — 동작을 바꾸는 판단
- `HandoverCutCause.LEGACY` 이름 — 롤백 창이 닫힌 뒤
- `TranscriptionMetrics` 의 커밋 뒤 실행 부분 — 공용 헬퍼 작업자 몫

## 채팅·노트 토픽 (같은 PR, 브랜치 refactor/app-747/agentchat-part 에서 옮겨 옴)

1. 노트 토픽 멤버십 판정을 하나로 합치고, 구독 순간 인프라 장애는 `UNAVAILABLE` 로 거절한다(asyncapi 사유 추가). 구독 등록부는 `NoteSubscriptionRegistry` 로 뗀다. 테스트 먼저.
2. common `afterCommit` 하나를 여섯 곳이 쓴다.
3. Dispatch 가 크리덴셜·표시 이름을 꺼낸다. `ClaimedApproval.workspaceId`, Create 합침, `StartedTurn` → String, heartbeat 상수 하나.
4. `AgentChatEventParser` + sealed `AgentChatEvent` 로 프레임을 한 번만 읽는다. 행은 `TurnRows`, 승인 row 는 `ToolApprovals`, 확정은 행이 실어 온 `resolves` 로만.
5. `TurnFrames.outcomeOf`, 종료 프레임은 ObjectMapper.
6. 주석 정리.

검증: `./gradlew spotlessCheck build`
