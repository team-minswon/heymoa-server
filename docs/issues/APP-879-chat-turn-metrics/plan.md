# 채팅 턴 관측 지표 구현 계획

- 이슈: [APP-879](https://linear.app/minswon/issue/APP-879)
- spec: docs `docs/app-879/chat-turn-metrics:projects/_미분류/APP-879/spec.md` @ `799dedf` (docs-commit 체크포인트 SHA. 읽은 docs base 는 `origin/main @ 31e804e`)
- 프로젝트 브랜치: 없음 (Linear 프로젝트 미지정)
- APP 브랜치: `feat/app-879/chat-turn-metrics` ← `dev`
- 병합: `dev` 로 PR 병합(`MOA_ISSUE_MERGE=squash`). 이 에이전트는 PR 까지만 연다
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 확인했고 어긋나지 않는다. 바뀌는 것은 Micrometer 시리즈뿐이고 `asyncapi.yml`·REST 는 안 건드린다. 프레임 이름은 `AgentChatEventNames` 에 있고 `thinking_delta` 는 진행 줄이 쓰는 이름이다(`heymoa-ai` `stream/events.py` 의 `_thinking`) |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 은 숫자 목표를 안 적는다. 버킷 상한 300초는 ai 턴 상한 280초(`p2-chat-metrics.md` §7)에서 왔고 `AgentChatTurnMetrics` 상수가 정본이 된다. 분포는 심은 뒤에 본다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `SettleAgentChatTurnHandler.settle` 호출자 5곳: `SendAgentChatMessageService` 2, `CancelAgentChatTurnService`, `FailStaleAgentChatTurnsService`(settle 2·settleUnread 1), `AgentChatStreamPump`. 테스트 호출자는 `rg "\.settle\("  src/test` 로 센다. `AgentChatMetrics.relayFinished` 호출자는 정산 하나. 생성자를 쓰는 곳(`SettleAgentChatTurnHandlerTest`·`FailStaleAgentChatTurnsServiceIT`·`AgentChatStreamPumpTest`·컨트롤러 시험)은 구현 단계에서 컴파일로 잡는다. 마이그레이션 없음 |
| 되돌리기 | 복구 비용은 얼마인가 | 코드만 되돌리면 끝이다. DB·계약·배포 순서 영향이 없다. 시리즈는 Prometheus 에 남지만 무해하다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문 둘은 운영 분포에 달려 있어 구현 단계에서 답할 수 없다. 첫째(분모 일치)는 가짜 모델 시험으로 확인하고, 둘째(버킷 적합성)는 심은 뒤 별도 판단이다. 사용자에게 물을 수 없는 실행이라 spec 결정 항목에 이유와 함께 적었다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/agentchat/infra/AgentChatTurnMetrics.kt` | (신규) | 새 시리즈 전부와 0 등록, 버킷 상수 |
| `src/main/kotlin/com/heymoa/agentchat/application/TurnObservation.kt` | (신규) | 파싱된 이벤트에서 첫 내용·첫 본문·마지막 내용 시각을 뽑는 순수 함수 |
| `src/main/kotlin/com/heymoa/agentchat/application/Settler.kt` | (신규) | 정산 주체 enum(`pump`·`watchdog`·`stop`·`send`) |
| `src/main/kotlin/com/heymoa/agentchat/infra/AgentChatMetrics.kt` | `relay.finished` 가 `outcome`·`traffic` | `code`·`settler` 라벨, 의미 있는 조합만 0 등록 |
| `src/main/kotlin/com/heymoa/agentchat/application/SettleAgentChatTurnHandler.kt` | 정산, `relayFinished` 호출 | `settler` 필수 인자, 정산 커밋 뒤 새 시리즈 기록 |
| `src/main/kotlin/com/heymoa/agentchat/application/SendAgentChatMessageService.kt`, `CancelAgentChatTurnService.kt`, `presentation/api/AgentChatStreamPump.kt` | `settle` 호출 | `settler` 인자만 더한다 |
| `src/main/kotlin/com/heymoa/agentchat/application/FailStaleAgentChatTurnsService.kt` | 1초 워치독 | 활성 턴 게이지·마지막 틱·건별 카운터 갱신 |
| `src/main/kotlin/com/heymoa/agentchat/presentation/api/AgentChatTurnEventsController.kt` | SSE 구독 | `stream.attach` 카운트 |
| 위 새 클래스·정산·워치독·컨트롤러의 시험 | | 단위 시험 추가 |

배치 결정: 새 지표는 `AgentChatMetrics` 가 아니라 새 `AgentChatTurnMetrics` 에 둔다(다른 이슈와의 충돌을 줄이고 파일 하나가 지표 집합을 소유). `relay.finished` 만 기존 클래스의 이름·대시보드 때문에 거기 남는다. 순수 함수는 `application` 에 두고 `TurnFrames` 는 건드리지 않는다.

## 순서

### 1. 내용 프레임 판정과 새 지표 클래스

- 바꾸는 것: `TurnObservation`(순수 함수)과 `AgentChatTurnMetrics`(타이머·카운터·0 등록)를 추가하고 그 단위 시험을 쓴다. 아직 아무도 부르지 않는다.
- 검증: `./gradlew test --tests '*TurnObservationTest' --tests '*AgentChatTurnMetricsTest'`
- 되돌리기: 신규 파일만이라 revert 하면 원상복구된다.

### 2. 정산 주체·실패 코드 라벨

- 바꾸는 것: `Settler` enum, `AgentChatMetrics.relayFinished` 에 `code`·`settler`, `settle` 의 필수 `settler` 인자와 호출 5곳. 기존 시험의 호출을 맞춘다.
- 검증: `./gradlew test --tests '*SettleAgentChatTurnHandler*' --tests '*CancelAgentChatTurnService*' --tests '*SendAgentChatMessageService*' --tests '*AgentChatStreamPumpTest'`
- 되돌리기: 이 커밋만 revert 하면 된다. 1 과 독립이다.

### 3. 정산에서 첫 내용·첫 본문·종결 공백 기록

- 바꾸는 것: `SettleAgentChatTurnHandler` 가 `afterCommit` 에서 `relayFinished` 뒤에 새 시리즈를 기록한다. 승인 카드가 있었던 턴과 `waiting_approval` 정산은 건너뛴다.
- 검증: 정산 단위 시험(가짜 모델 프레임 목록으로 값이 들어가는지, `thinking_delta` 만이면 `content_missed`, 취소·실패 포함).
- 되돌리기: 이 커밋만 revert.

### 4. 워치독 지표

- 바꾸는 것: `FailStaleAgentChatTurnsService` 가 틱 끝에 활성 턴 게이지와 마지막 틱 시각을 갱신하고 `timeOut` 성공 시 `watchdog.timed_out{reason}` 를 센다. `findAllLive()` 가 던지면 틱 시각을 안 갱신한다.
- 검증: `./gradlew test --tests '*FailStaleAgentChatTurnsService*' --tests '*StaleTurnsTest'`
- 되돌리기: 이 커밋만 revert.

### 5. SSE attach 카운터

- 바꾸는 것: `AgentChatTurnEventsController.subscribe` 가 펌프 제출 성공 뒤 `cursor` 라벨로 센다.
- 검증: `./gradlew test --tests '*AgentChatTurnEventsControllerApiTest'`
- 되돌리기: 이 커밋만 revert.

## 마지막 관문

`./gradlew spotlessCheck build` 를 마지막에 한 번 통째로 돈다. CI 는 평소 테스트를 안 돌리므로(`CI_TESTS` 변수) 로컬 실행이 유일한 시험이다.

## 안 하는 것

- 목표 값·알람·대시보드, ai 하트비트·락 변경(APP-882·883), ai 쪽 지표.
- 프레임 간 최대 간격과 종료 프레임→정산 지연 지표.
- `relay.duration` Timer 의 라벨 확장.
- `NoteTopic*`·`transcription` 패키지, 아웃박스, `TestTraffic`.
