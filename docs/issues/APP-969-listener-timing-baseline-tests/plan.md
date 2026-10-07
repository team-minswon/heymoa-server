# 이벤트 처리 시점 기준선 테스트 — 동기 · 커밋 뒤 · 비동기 · 직접 afterCommit — 구현 기록

- 이슈: APP-969 (PRO-57-I05). 정본은 docs `projects/PRO-57-…/docs/issues/PRO-57-I05-listener-timing-baseline-tests.md`, 설계는 같은 폴더 위 `docs/architecture.md`(「이벤트 처리 시점」), 시나리오는 `docs/qa.md`(Q2·Q17)
- 기준: 프로젝트 브랜치 `pro-57/하나의-boot-안에서-ws와-api-경계-분리`(APP-944 기준선 · APP-946 `RepoLayout` 포함)
- 이벤트 타입 이동도 처리 시점 변경도 하지 않았다. `src/main` 은 한 줄도 안 바뀌었고 시험과 시험 자원만 더했다. 모듈 분할은 하지 않았다

## 산출물

| 파일 | 무엇 |
|---|---|
| `src/test/resources/baseline/event-listener-timing.txt` | 기준 목록. 리스너 처리 시점 · 발행 지점 · 직접 afterCommit · 이벤트별 실행 순서와 영향 판단 · 재시도 경로. 형식 설명이 파일 머리에 있다 |
| `src/test/kotlin/com/heymoa/support/EventTimingScanner.kt` | 소스에서 같은 목록을 읽는다. 키는 클래스·이벤트의 **단순 이름**이라 패키지·경로와 무관하다 |
| `src/test/kotlin/com/heymoa/support/EventListenerTimingBaselineTest.kt` | 기준과 소스를 맞대고, 어긋나면 리스너 이름 · 기준 처리 시점 · 실제 처리 시점을 출력하며 실패한다 |
| `ApplyLateMeetingRelationsHandlerIT` (새) | 확정 뒤 관계 반영의 같은 트랜잭션 · 롤백 시험. 이 리스너는 기존 시험이 하나도 없었다 |
| 기존 IT 3개에 시험 추가 | `RevokeToolConnectionsOnMembershipEndedIT` · `RevokeAgentDelegationsOnMembershipEndedIT` · `CreateDiarizationJobOnMeetingEndIT` 에 롤백 시험 |

소스는 `RepoLayout.current.kotlinSources()` 로 읽는다(작업 디렉터리 무관, 소스가 0개면 실패). 기준 파일은 클래스패스 자원이라 시험이 모듈로 옮겨가도 함께 간다. 기존 `docs/issues/APP-944-…/listeners.sh` 와 `baseline/listeners.txt` 는 **그대로 둔다** — 그쪽은 시작 시점 비교(모듈 이동 전·후 `diff`)이고 이쪽은 시험으로 승격한 것이다.

## 처리 시점 분류

| TIMING | 선언 | 의미 |
|---|---|---|
| `SYNC` | `@EventListener` | 발행 스레드에서 동기, 발행 쪽 트랜잭션 안 |
| `AFTER_COMMIT` | `@TransactionalEventListener` | 커밋 뒤. 발행 때 트랜잭션이 없으면 안 돈다 |
| `AFTER_COMMIT+FALLBACK` | `fallbackExecution = true` | 트랜잭션이 없으면 발행 스레드에서 즉시 (`NoteTopicEventListener` 하나) |
| `ASYNC(풀)+...` | `@Async` 가 더해짐 | 전용 풀 스레드, 트랜잭션 비연속 (`OutboxCommitKick`, 풀 `OUTBOX_KICK_EXECUTOR`) |
| `afterCommit` 줄 | `afterCommit { }` 헬퍼 | 트랜잭션 안이면 커밋 뒤, **밖이면 즉시 실행**. 롤백이면 안 돈다 |
| `sync-register` 줄 | `registerSynchronization` 직접 | `afterCommit` 헬퍼 한 곳뿐 |

**트랜잭션 없는 발행** 은 `publish` 줄의 `tx=` 로 적는다. `ANNOT` 은 그 함수나 클래스에 `@Transactional` 이 있다는 뜻이고 시험이 소스에서 확인한다. 소스에서 안 읽히는 경계(`TransactionTemplate`, 호출자)는 `UNDECLARED(사유)` 로 사람이 적고, 사유가 비면 시험이 실패한다. 판단 결과는 이렇다.

- `AFTER_COMMIT`(fallback 없음) 리스너가 받는 이벤트의 발행 지점은 `OutboxEventRepositoryImpl#save` 를 뺀 전부가 `ANNOT` 이거나 `UNDECLARED` 의 사유가 트랜잭션 안(`TransactionTemplate`, `@Transactional` 호출자)이다. 트랜잭션 밖에서 발행해 조용히 안 도는 지점은 소스로 확인되지 않는다
- 트랜잭션 밖에서 발행하는 곳(`UtteranceWriter#publishTopicEvent` 전사 핫패스, `TranscriptionDrainScheduler#run`)은 받는 쪽이 `fallbackExecution` 리스너(노트 토픽)이거나 트랜잭션과 무관한 `SYNC` 종료 준비라 안전하다
- `OutboxEventRepositoryImpl#save` 는 호출자 트랜잭션에 따르고, 밖이면 알림이 버려지지만 poller 가 보낸다(그 클래스 KDoc 의 약속이고 `retry` 줄에 poller 를 적었다)

## 이벤트가 둘 이상 리스너를 가질 때 (실행 순서와 영향 판단)

`NoteTopicEventListener` 는 `NoteTopicEvent` **상위 타입**을 받으므로 `NoteMeetingEndedEvent`·`RelationChangedEvent` 등도 같이 받는다. APP-944 인벤토리는 이벤트를 선언 타입으로만 세서 이 둘이 안 보였고, 시험은 상위 타입 폐포로 센다. `@Order` 는 어디에도 없다.

| 이벤트 | 순서 (`>` 는 단계, `,` 는 같은 단계) | 근거 | 영향 | 비고 |
|---|---|---|---|---|
| `ContextClosedEvent` | `AgentChatStreamPump`, `TranscriptionDrainScheduler` | **빈 등록 순서에 기댐** | **있음** | 드레인은 최대 25초 막고 펌프는 닫기 창을 기록만 한다. 펌프가 먼저여야 열린 채팅 SSE 가 드레인 동안 닫기 예약을 받는다. 지금 순서는 펌프 → 드레인(APP-944 인벤토리 `#1`·`#2`)이라 의도대로지만 우연이다. **I16 이 `@Order` 로 고정**하며 뒤집혀 있으면 고치지 않고 보고한다(Q17) |
| `LoadBalancerDrainingEvent` | `AgentChatStreamPump`, `NoteTopicSubscriptionInterceptor` | 빈 등록 순서에 기댐 | 없음 | 서로의 상태를 읽지 않는다 |
| `SessionDisconnectEvent` | `NoteTopicSubscriptionInterceptor`, `TranscriptionStompController` | 빈 등록 순서에 기댐 | 없음 | 서로 다른 상태를 지운다 |
| `NoteMeetingEndedEvent` | `CreateDiarizationJobOnMeetingEnd` > `NoteTopicEventListener`, `RequestMeetingAnalysisOnMeetingSettled` | 단계로 앞이 고정, 뒤 둘은 빈 등록 순서 | 없음 | 잡 생성이 같은 트랜잭션이라 항상 먼저다. 뒤 둘은 서로 안 읽는다 |
| `NoteAudioSealedAfterMeetingEndEvent` | `CreateDiarizationJobOnMeetingEnd` > `RequestMeetingAnalysisOnMeetingSettled` | 단계로 고정 | 없음 | 분석 요청은 잡 행이 보이는 커밋 뒤다 |
| `RelationChangedEvent` | `ApplyLateMeetingRelationsHandler` > `NoteTopicEventListener` | 단계로 고정 | 없음 | 발행 지점이 `@Transactional` 이라 fallback 을 안 탄다 |
| `TranscriptAnalysisRunCompletedEvent` | `RequestMeetingAnalysisOnMeetingSettled`, `TranscriptAnalysisPublishScheduler` | 빈 등록 순서에 기댐 | 없음 | 서로 다른 일이고 발행 kick 은 tick 이 줍는다 |
| `WorkspaceMembershipEndedEvent` | `RevokeAgentDelegationsOnMembershipEnded`, `RevokeToolConnectionsOnMembershipEnded` | 빈 등록 순서에 기댐 | 없음 | 서로 다른 테이블, 같은 트랜잭션·락 안이고 한쪽이 실패하면 전체 롤백 |

영향이 있다고 판단한 것은 `ContextClosedEvent` 하나다. 모듈을 컷하면 빈 등록 순서가 바뀔 수 있으므로 I16 이 먼저 `@Order` 를 넣어야 한다. 이 이슈는 그 사실을 기준 파일에 못박아 두었을 뿐 순서를 바꾸지 않았다. 순서와 근거는 시험이 소스에서 다시 계산해 기준과 맞대므로 `@Order` 가 들어오면 근거가 `@Order 로 고정` 으로 바뀌어 기준 줄을 고치게 된다.

## 동기 리스너 대응표 (기존 시험 · 신규 시험)

동기(`SYNC`) 리스너 줄 11개 중 **같은 트랜잭션이 롤백되면 결과도 사라져야 하는** 것은 도메인 리스너 4개 클래스(이벤트 기준 5줄)다. 나머지 6줄(4개 클래스)은 소켓·종료 이벤트의 인프라 리스너라 트랜잭션이 없다.

| 리스너 (이벤트) | 기존 시험 | 기존이 롤백을 보나 | 신규 시험 |
|---|---|---|---|
| `CreateDiarizationJobOnMeetingEnd` (`NoteMeetingEndedEvent`) | `CreateDiarizationJobOnMeetingEndIT` 5건(리스너를 직접 불러 가드를 본다), `EndMeetingServiceIT`·`EndMeetingServiceSealIT`(잡 생성) | 아니오 | `회의 종료를 감싼 트랜잭션이 롤백되면 잡도 함께 사라진다` |
| `CreateDiarizationJobOnMeetingEnd` (`NoteAudioSealedAfterMeetingEndEvent`) | 위와 같음, `SettleTimedOutMeetingAudioHandlerIT` | 아니오 | `오디오 봉인을 감싼 트랜잭션이 롤백되면 잡도 함께 사라진다` |
| `RevokeToolConnectionsOnMembershipEnded` | `RevokeToolConnectionsOnMembershipEndedIT` 4건(추방·탈퇴·남는 연동) | 아니오 | `추방을 감싼 트랜잭션이 롤백되면 연동 해제도 함께 되돌려진다` |
| `RevokeAgentDelegationsOnMembershipEnded` | `RevokeAgentDelegationsOnMembershipEndedIT` 5건(동시 회수 겹침 포함) | 아니오 | `내보내기를 감싼 트랜잭션이 롤백되면 위임 회수도 함께 되돌려진다` |
| `ApplyLateMeetingRelationsHandler` (`RelationChangedEvent`) | **없음** (소스를 `grep` 해도 시험이 참조하지 않는다) | — | `ApplyLateMeetingRelationsHandlerIT` 2건: 덧붙이면 같은 호출에서 승인 지식에 관계가 열린다 · 덧붙이기를 감싼 트랜잭션이 롤백되면 지식 관계와 사건이 함께 사라진다 |
| `AgentChatStreamPump` (`ContextClosedEvent`·`LoadBalancerDrainingEvent`) | `AgentChatStreamPumpTest` | 해당 없음(트랜잭션 없음) | 없음 |
| `TranscriptionDrainScheduler` (`ContextClosedEvent`) | `TranscriptionDrainSchedulerTest` | 해당 없음 | 없음 |
| `NoteTopicSubscriptionInterceptor` (`LoadBalancerDrainingEvent`·`SessionDisconnectEvent`) | `NoteTopicSubscriptionInterceptorTest` | 해당 없음 | 없음 |
| `TranscriptionStompController` (`SessionDisconnectEvent`) | `TranscriptionStompControllerTest` | 해당 없음 | 없음 |

신규 시험의 모양은 모두 같다. `TransactionTemplate` 안에서 트리거(서비스 호출 또는 이벤트 발행)를 한 뒤 **그 트랜잭션 안에서 효과가 이미 보이는지** 단언하고, `setRollbackOnly` 로 끝낸 뒤 **효과가 사라졌는지** 단언한다. 앞 단언이 있어야 「같은 트랜잭션」을 가른다 — 커밋 뒤 리스너면 안에서 안 보여 깨지고, 별도 트랜잭션(`REQUIRES_NEW`)이면 뒤 단언이 깨진다. 컨텍스트는 기존 `AbstractIntegrationTest` 한 벌을 쓰고 새 컨텍스트·기반 클래스·fixture 별칭을 만들지 않았다.

## 완료 기준 증거

**1. 목록과 실제 선언이 다르면 리스너 이름 · 기준 처리 시점 · 실제 처리 시점을 출력하며 실패한다.**

`@EventListener` 를 `@TransactionalEventListener` 로 일부러 바꿔(동기 도메인 리스너 4개 파일, `import` 와 어노테이션) `EventListenerTimingBaselineTest` 를 돌렸다. 되돌린 뒤 `git status` 에서 `src/main` 은 깨끗하다.

```
리스너 ApplyLateMeetingRelationsHandler (이벤트 RelationChangedEvent): 기준 처리 시점=SYNC, 실제 처리 시점=AFTER_COMMIT
리스너 CreateDiarizationJobOnMeetingEnd (이벤트 NoteAudioSealedAfterMeetingEndEvent): 기준 처리 시점=SYNC, 실제 처리 시점=AFTER_COMMIT
리스너 CreateDiarizationJobOnMeetingEnd (이벤트 NoteMeetingEndedEvent): 기준 처리 시점=SYNC, 실제 처리 시점=AFTER_COMMIT
리스너 RevokeAgentDelegationsOnMembershipEnded (이벤트 WorkspaceMembershipEndedEvent): 기준 처리 시점=SYNC, 실제 처리 시점=AFTER_COMMIT
리스너 RevokeToolConnectionsOnMembershipEnded (이벤트 WorkspaceMembershipEndedEvent): 기준 처리 시점=SYNC, 실제 처리 시점=AFTER_COMMIT
```

같은 변경에서 이 시험의 다른 케이스 셋이 더 실패했다 — 순서 줄은 `기준 순서=… (단계로 고정), 실제 순서=… (빈 등록 순서에 기댐)` 으로, `ApplyLateMeetingRelationsHandler` 의 `publish` 줄은 `tx=UNDECLARED` 가 `tx=ANNOT` 으로(커밋 뒤 리스너에는 트랜잭션이 없어 발행 쪽 줄이 바뀐다), `retry` 줄은 새로 필요한 리스너 5개를 이름으로 지목했다. 그리고 이 변경에서 새 롤백 시험도 전부 실패했다(도구 연동 · 위임 · 잡 둘 · 확정 뒤 관계 둘). 실패 출력 모양은 순수 함수 `diffListeners` 로 따로 시험하므로(`기준과 다를 때의 실패 출력은`) 출력 형식이 조용히 바뀌지도 않는다.

**2. 동기 리스너마다 롤백 시험이 있고 기존·신규 대응표가 있다.** 위 표. 도메인 동기 리스너 4개 클래스(5줄) 모두 신규 롤백 시험이 있다. 인프라 동기 리스너 4개 클래스는 트랜잭션이 없어 해당 없음으로 표시했다.

**3. 리스너가 둘 이상인 이벤트마다 순서와 영향 판단이 목록에 있다.** 위 표, 기준 파일의 `order` 줄 8개. 시험이 소스에서 둘 이상인 이벤트를 다시 계산해, 새 이벤트가 둘 이상이 되면 `order` 줄이 없다고 실패하고 영향 판단이 비어도 실패한다.

**4. 기준선 대조(`docs/qa.md`)를 통과한다.** 아래.

## 기준선 대조 (기준 커밋 `c0c98a8a` = APP-944 기준)

- **계약 해시**: 이 워크트리에서 `contract.sh build` 후 `compare baseline/contract.sha256` → `계약 산출물: 차이 없음`, 0. `openapi3.yml` `2f7b0792…a7f276`, `asyncapi.yml` `56b8892c…b0a53` 로 기준과 같다
- **인벤토리**: 전체 `build` 가 쓴 `build/baseline/inventory.txt` 와 `baseline/inventory.txt` 가 `cmp` 동일. `ContextInventoryIT` 는 이 이슈 전후 같은 컨텍스트 한 벌을 쓴다
- **리스너 목록(APP-944)**: `listeners.sh compare` → 차이 없음, 0. 소스의 선언을 안 바꿨으니 당연하다
- **테스트 목록**: `test-results.sh compare` 의 차이는 **새 시험 줄만**이다 — 이 이슈의 14건(`EventListenerTimingBaselineTest` 8 · `ApplyLateMeetingRelationsHandlerIT` 2 · 기존 IT 3개에 롤백 4)과 APP-946 의 `RepoLayoutTest` 7건(기준 `baseline/test-results.txt` 가 APP-944 시점이라 프로젝트 브랜치에 이미 있던 것이다). 기준에 있던 케이스가 사라지거나 결과가 바뀐 줄은 없다. 기준 파일은 이 이슈에서 안 바꿨다

## 마지막 게이트

`./gradlew spotlessCheck build` — 통과, 3분 37초, 2945건 중 실패 0 · skip 0 (기준 2924 + APP-946 7 + 이 이슈 14). `TranscriptionDrainSchedulerTest` 는 이번 전체 실행에서 실패하지 않았다. 단독 재실행은 필요하지 않았다.

## 알아 둘 것

- **`listeners.sh`(APP-944)가 놓치는 것을 시험이 잡았다.** `fun x() = afterCommit { … }` 처럼 `fun` 선언과 같은 줄에 있는 `afterCommit {` 는 `listeners.sh` 가 `fun` 분기에서 다음 줄로 넘어가 세지 않는다. 그래서 `baseline/listeners.txt` 의 `[afterCommit]` 줄에는 `MeetingAnalysisLifecycleLog`·`MeetingReviewLifecycleLog`·`ProjectAnalysisLifecycleLog` 의 대부분과 `TranscriptionMetrics#sessionInterrupted` 등이 빠져 있다. 새 시험의 기준은 이 줄들을 포함한 상위 집합(`afterCommit` 줄 22개)이다. APP-944 파일은 건드리지 않았다. 필요하면 후속으로 `listeners.sh` 를 고친다(그러면 `listeners.txt` 기준도 갱신해야 한다)
- **시험은 소스를 줄 단위로 읽는다.** 줄 맨 앞의 애너테이션과 `fun` 선언, `publishEvent`·`afterCommit {` 호출을 읽고 KDoc·주석 줄은 건너뛴다. 애너테이션을 한 줄에 `fun` 과 이어 쓰거나 이벤트를 변수로 발행하면(`publishEvent(변수)`) 이벤트 이름이 `(변수)` 로 나온다 — 현재는 `UtteranceWriter` 의 파라미터 타입으로 풀리고 `PublishTranscriptAnalysisRunService` 의 메서드 참조(`(메서드 참조)`)만 풀리지 않는다
- 이 시험은 선언을 되읽는 거울에 가깝다. 거울이 아닌 이유는 선언이 지키는 위험(트랜잭션 의미)을 기준 파일의 **사람이 쓴 판단**(`order` 영향 · `retry` · `UNDECLARED` 사유)에 묶었기 때문이고, 그 판단은 소스에서 안 읽힌다. 처리 시점을 바꾸는 PR 은 기준 줄과 판단을 같이 고쳐야 통과한다
- 빈 등록 순서는 시험이 못 본다(정적 소스 읽기). 런타임 순서는 APP-944 인벤토리의 `#1`·`#2` 가 기록한다. `@Order` 로 고정하는 일은 I16 이다

## 기준 목록 갱신 규칙

기준 파일 머리와 시험 KDoc 에도 같은 내용이 있다.

1. 시험이 실패하면 바뀐 처리 시점이 의도인지 먼저 정한다. 의도가 아니면 소스를 되돌린다
2. 의도라면 같은 PR 에서 기준의 해당 줄을 고치고, 그 줄과 엮인 판단(`order`의 영향, `retry`, `UNDECLARED` 사유)을 다시 적는다. 새 동기 리스너를 더하면 롤백 시험도 더한다(`ApplyLateMeetingRelationsHandlerIT` 모양)
3. PR 설명에 기준 파일을 바꾼 사유를 적는다. 줄을 지워 통과시키지 않는다
4. 이벤트 타입을 옮기거나 파일을 모듈로 옮기면 키가 단순 이름이라 기준은 그대로 통과해야 한다. 통과하지 않으면 이동이 처리 시점을 바꾼 것이다
5. 이 기준과 APP-944 `listeners.txt` 는 별개다. 둘 다 처리 시점을 다루지만 APP-944 쪽은 이동 전·후 `diff` 용이고 이쪽은 시험이다
