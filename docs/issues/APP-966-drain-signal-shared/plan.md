# 드레인 신호 타입의 공용 위치 — 구현 기록

- 이슈: APP-966 (PRO-57-I16). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I16-drain-signal-shared.md`
- 기준: 프로젝트 브랜치 `pro-57/하나의-boot-안에서…` (APP-981·984·988 포함). 드레인 시간 값·스케줄러·ECS 클라이언트는 안 건드렸다

## 변경

| 무엇 | 어떻게 |
|---|---|
| `LoadBalancerDrainingEvent` | `common/application` → `shared/application/event` (`git mv`, package·import 줄만). 발행 1곳·구독 2곳·단위 시험 1곳의 import 를 고쳤다. `rg -l LoadBalancerDrainingEvent src/main/kotlin` 이 가리키는 파일이 전부 `com.heymoa.shared.application.event` 를 import 한다 |
| 종료 리스너 순서 | `AgentChatStreamPump.onShutdown` `@Order(LOWEST_PRECEDENCE - 1)`, `TranscriptionDrainScheduler.onShutdown` `@Order(LOWEST_PRECEDENCE)` |
| `EventTimingScanner` | `@Order(Ordered.LOWEST_PRECEDENCE - n)` 를 `Int.MAX_VALUE - n` 으로 읽는다(숫자만 읽던 정규식은 `- 1` 을 1 로 읽었다) |
| 기준 `event-listener-timing.txt` | `ContextClosedEvent` 순서 줄을 "빈 등록 순서에 기댐" → "@Order 로 고정" 으로 고쳤다(I05 가 I16 에 맡긴 줄) |
| 시험 | `DrainSignalIT`(단일 jar, 신호 한 번 → 노트 구독 소켓 종료 + 펌프 닫기 창 예약), `ShutdownListenerOrderTest`(순서). 테스트 지원 `NoteTopicSocket` 에 `isConnected`·`awaitClosed` |
| 규칙 문서 | `architecture.md` 이벤트 절에 `@Order` 고정 기준 한 항목 |

## 종료 리스너 순서 측정 (착수 때)

실제 컨텍스트(`AbstractIntegrationTest`)에서 `ContextClosedEvent` 의 리스너 목록을 `AbstractApplicationEventMulticaster.getApplicationListeners` 로 읽었다. 이동 전 순서는 `AgentChatStreamPump.onShutdown`(16) → `TranscriptionDrainScheduler.onShutdown`(17)로, 이슈가 요구한 순서(펌프 먼저)와 **같았다**. 그래서 보고할 어긋남은 없고 그 순서를 `@Order` 로 고정만 했다. 고정 뒤 같은 측정에서 펌프가 앞서고 드레인이 맨 끝인 것을 다시 확인했다.

## 판단 근거

- 값을 `LOWEST_PRECEDENCE`·`-1` 로 잡은 이유 — 숫자 1·2 를 주면 두 리스너가 스프링 인프라 리스너(`@Order` 없는 스레드 풀 종료 등) **앞**으로 간다. 드레인은 그 뒤에 있던 것이라 위치를 안 바꾸려고 맨 끝에 뒀다. 펌프는 닫기 창 값을 적을 뿐이라 인프라 리스너 앞으로 옮겨져도 영향이 없고, 드레인보다 앞이라는 것이 요점이다(이동 전 순서와 다른 점은 이것 하나다)
- `ShutdownListenerOrderTest` 는 일부러 드레인을 먼저 등록하고 빈 이름도 앞서게 한다. 펌프의 `@Order` 를 지우면 실패하는 것을 확인했다(첫 판은 `GenericApplicationContext` 라 `@EventListener` 가 처리되지 않아 지워도 통과했다 — `AnnotationConfigApplicationContext` 로 바꿔 잡았다)
- `DrainSignalIT` 의 SSE 쪽은 펌프의 `closeWindow`(private) 를 리플렉션으로 읽는다. 실제 SSE 연결은 AI·Valkey 스트림이 있어야 해서 단일 jar 에서 신호가 펌프에 닿는지만 본다. 단위 시험(`AgentChatStreamPumpTest`)이 창 안에서 닫히는 동작을 이미 본다
- 노트 구독 종료는 실제 STOMP 소켓으로 본다(구독이 등록된 뒤 신호 → 10초 창 안에 서버가 닫음). 최대 약 10초 걸린다

## 안 한 것

드레인 시간 값, 스케줄러·ECS 클라이언트 이동(I31), `drainAll` 호출과 신호 발행 분리.

## 충돌 가능 파일

`harness/rules/architecture.md`(이벤트 절), `event-listener-timing.txt`, `EventTimingScanner.kt`, 세 소비자 파일의 import 블록, `TranscriptionSocket.kt`(테스트 지원).

## 증거

- `./gradlew spotlessCheck build` 통과(4분 13초). `TranscriptionDrainSchedulerTest` 는 전체 실행에서 실패하지 않았고(기준 불안정 목록 대상) 단독으로도 통과했다
- 기준 대조 `test-results.sh compare` — 줄어든 케이스·이름이 바뀐 케이스 0. 늘어난 것은 이 이슈의 시험 2건과, 이 브랜치에 먼저 들어온 선행 이슈의 시험(`BoundaryRuleTest`·`EventListenerTimingBaselineTest`·`RepoLayoutTest` 등)이다
- `listeners.sh compare` — 차이는 두 `onShutdown` 줄의 `order=@Order(...)` 두 곳뿐이다(`baseline/listeners.txt` 는 APP-944 의 산출물이라 고치지 않았다. 갱신은 PRO-57 마무리에서 한 번에 한다)
- 계약(openapi3·asyncapi) 산출물은 건드리지 않았다. 허용 목록(`src/test/resources/boundary/*.txt`)은 변화 없음(이 타입은 목록에 없었다)
