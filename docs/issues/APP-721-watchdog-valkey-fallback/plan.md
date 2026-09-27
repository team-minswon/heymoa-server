# 워치독 Valkey 폴백 구현 순서

- 이슈: [APP-721](https://linear.app/minswon/issue/APP-721)
- spec: docs `docs/app-721/watchdog-valkey-fallback:projects/_미분류/APP-721/spec.md` @ `0805399`
- 프로젝트 브랜치: 없음 (프로젝트 없는 이슈)
- APP 브랜치: `fix/app-721/watchdog-valkey-fallback` ← `dev`
- 병합: APP → `dev` squash, 마지막 관문 통과 뒤
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. `asyncapi-web-server.yml` 의 `turn_failed` 는 server 가 만들고 `SettleAgentChatTurnHandler.terminalFrameOf` 가 커밋 뒤 쓴다. 빈 프레임 정산도 같은 경로로 `turn_failed` 쓰기를 시도하고, Valkey 가 죽어 있으면 `appendAfterCommit` 의 warn 으로 끝난다(지금과 같은 실패 모드) |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | spec 은 숫자를 안 옮겼다. `STALE_WINDOW` 는 코드 주석대로 안 잰 값이고 이번에 안 바꾼다. 운영 발생 기록이 없다는 것은 spec 에 짐작 아닌 「확인 안 함」으로 적혀 있다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `settle` 호출자는 `AgentChatStreamPump`·`CancelAgentChatTurnService`·`SendAgentChatMessageService`·워치독 넷이고 시그니처를 안 바꾼다. 새 진입점은 워치독만 부른다. 목: `SendAgentChatMessageServiceTest`(relaxed)·`AgentChatStreamPumpTest`·`AgentChatTurnEventsControllerDocsTest` 는 `settle` 만 스텁해 영향 없다. 마이그레이션 없음 |
| 되돌리기 | 복구 비용은 얼마인가 | 커밋 revert 로 끝난다. 스키마·계약 변경이 없다. 이미 굳힌 턴은 원래 멈춘 턴이라 되돌릴 대상이 아니다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 열린 질문 없음. 이슈 첫 안(`updatedAt` 만)에서 「직전에 본 진행 시각」을 더한 것은 ② 설계 확정 댓글에 남겼다 |

## 건드리는 것

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/kotlin/com/heymoa/agentchat/application/FailStaleAgentChatTurnsService.kt` | `tail` 이 던지면 그 턴을 건너뛴다 | 턴별 마지막 진행 시각을 메모리에 두고, `tail` 이 던지면 그것과 `updatedAt` 으로 판정해 스트림 없이 굳힌다. 안 굳히면 예외를 그대로 올린다 |
| `src/main/kotlin/com/heymoa/agentchat/application/SettleAgentChatTurnHandler.kt` | `settle` 이 늘 `readAll` 부터 부른다 | 빈 프레임으로 정산하는 진입점 하나 추가. 기존 `settle` 은 그대로 |
| `src/test/kotlin/com/heymoa/agentchat/application/FailStaleAgentChatTurnsServiceIT.kt` | 꼬리 기반 판정 시험 | Valkey 가 죽은 경우 시험 넷(넷째는 tick 당 `tail` 한 번·쓰기 없음). `tail`·`readAll` 이 `RedisConnectionFailureException` 을 던지고 `append`·`markCancelled` 도 던지는 spyk 로 조립한 워치독을 쓴다 |

## 순서

### 1. Valkey 다운 시험 추가 (빨강)

- 바꾸는 것: IT 에 시험 셋 — (a) `updatedAt` 6분 전, 첫 tick 에 `tail` 이 던지면 `TURN_TIMEOUT` 으로 굳는다 (b) `updatedAt` 1분 전이면 그대로 (c) 꼬리 1분 전을 한 번 본 뒤 Valkey 가 죽으면 `updatedAt` 이 7분 전이어도 그대로
- 검증: `./gradlew test --tests '*FailStaleAgentChatTurnsServiceIT'` — (a) 가 빨간 것을 눈으로 본다
- 되돌리기: 시험만 있는 커밋이라 revert 로 끝난다. 이 단계는 구현과 한 커밋에 합친다

### 2. 폴백 구현 (초록)

- 바꾸는 것: 위 두 main 파일
- 검증: 같은 명령으로 IT 전부 초록, 이어 `./gradlew test --tests '*SettleAgentChatTurnHandlerIT'`
- 되돌리기: 이 커밋만 revert 하면 dev 와 같다

## 마지막 관문

구현 커밋 전에 워크트리에서 `./gradlew spotlessCheck build` 를 한 번 통째로 돈다. server CI 는 테스트를 끈 상태라 이것이 사실상 유일한 시험 관문이다.

## 안 하는 것

- `STALE_WINDOW` 값 변경, 박동·리퍼, ai·web 변경 — spec 범위 밖.
- Valkey 복구 뒤 부분 답 되살리기 — spec 범위 밖.
