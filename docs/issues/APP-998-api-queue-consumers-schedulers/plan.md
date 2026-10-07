# 큐 소비자 · 스케줄러의 api 이전 (I55) — 구현 기록

- 이슈: APP-998 (PRO-57-I55). 이동은 `git mv` 이고 파일 내용은 바뀌지 않았다(rename 100%). 로거 선언 클래스도 패키지가 그대로다
- 변경: 조립 모듈 `src/main/kotlin` 의 `@Scheduled`·`@SqsListener` 선언 파일 10개를 `api/src/main/kotlin/<같은 경로>` 로 옮겼고, `harness/rules/architecture.md` 모듈 절에 한 문장을 더했다. 빌드 설정·규칙 테스트·허용 목록은 바꾸지 않았다

## 이동 목록 (10)

| 도메인 | 파일 |
|---|---|
| agentchat | `AgentChatTurnWatchdogScheduler` |
| agentdelegation | `AgentOAuthCleanupScheduler` |
| analysis | `AnalysisRequestExpiryScheduler` |
| auth | `DesktopAuthCleanupScheduler` (APP-982 가 import 하지 않아 남아 있던 것 — 이 이슈 대상) |
| diarization | `DiarizationScheduler` |
| outbox | `OutboxPublishScheduler`, `SqsMessageListener`(consumer) |
| proposal | `TranscriptAnalysisPublishScheduler` |
| transcription | `SettleTimedOutMeetingAudioScheduler`, `TranscriptionWatchdogScheduler` |

판정: 10개 모두 import 하는 것이 `core`(application)와 `api` 로 간 infra(`OutboxSchedulerConfig.OUTBOX_SCHEDULER`·`TranscriptAnalysisPublishProperties`)뿐이라 realtime 소속이 아니다. 전용 풀 설정(`OutboxSchedulerConfig`·`SummaryRedispatchSchedulerConfig`)은 APP-990 이 이미 `api` 에 옮겨 놓아 풀 이름 상수를 import 하는 스케줄러와 같은 모듈이 됐다. 컴파일러가 조립 클래스 import 를 요구하지 않았다 — 포트 우회 없음.

realtime 에 남은 것(APP-1001/995): `TranscriptionDrainScheduler`, `TranscriptionLeaseScheduler`, `NoteTopicSubscriptionInterceptor`(@Scheduled 1개). 조립 분류 `SchedulingConfig`·`ClockConfig` 는 건드리지 않았다.

## 증거

`rg -n '^ *@(Scheduled|SqsListener)[(]' <모듈>/src/main -l`: 조립(루트 `src/main`) 0건 / `api` 9파일(DiarizationScheduler 는 @Scheduled 2개) / `realtime` 3파일.

| 기준 | 결과 |
|---|---|
| `./gradlew clean spotlessCheck build` | BUILD SUCCESSFUL 4m20s (PackageLayoutTest·ApplicationYamlTest 포함. `RepoLayout.kotlinSources()` 가 모든 모듈 `src/main/kotlin` 을 읽는다) |
| 계약 해시(`contract.sh build` → `compare baseline`) | 차이 없음 (openapi3 `2f7b0792…`, asyncapi `56b8892c…`) |
| 테스트 목록 | 테스트 파일을 하나도 안 건드렸으니 목록 불변. 기준선(c0c98a8a) 대비 차이는 앞선 이동 이슈의 것(`test-results.sh compare` 의 `<` 는 앞선 개명) |
| 인벤토리 | 팁(`375cb2c6`)에서 `ContextInventoryIT` 로 만든 인벤토리와 이 변경의 인벤토리가 `diff` 로 동일. `scheduled` 섹션은 c0c98a8a 기준과도 동일 |
| EventListenerTimingBaselineTest | 통과(build 안) |

참고: c0c98a8a 기준 인벤토리와 `listeners.sh compare` 의 차이(`TranscriptAnalysisRunCompletedEvent` 의 같은 order 두 리스너 순서 뒤바뀜 등)는 이 이슈 이전(팁)부터 있었다.

## 남은 위험 · 충돌 가능 파일

- `harness/rules/architecture.md`(모듈 절 14행)와 `api/build.gradle.kts`(이번엔 안 바꿈)는 APP-1002·APP-987 과 충돌 가능
- jar·docker build·단일 jar 기동 health UP, SQS 리스너 자동 시작 확인은 이 에이전트가 하지 않았다. 컨텍스트 전체 기동은 `ContextInventoryIT`(build 안)가 덮는다
