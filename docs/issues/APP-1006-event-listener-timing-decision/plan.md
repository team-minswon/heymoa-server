# APP-1006 이벤트 리스너 처리 시점 결정표 (코드 변경 없음)

- 원본은 코드와 `src/test/resources/baseline/event-listener-timing.txt`(APP-969)입니다. 이 문서는 그 값을 옮기지 않고 **결정과 근거**만 적습니다. 클래스 위치·실행기 크기·기본값은 아래 경로의 소스를 보세요.
- 확인하지 못한 것은 「추정」입니다.

## 결론

SYNC 리스너는 유지합니다. 커밋 뒤 리스너 중 재시도 경로(스케줄러·poller)가 있는 것도 유지합니다. 노트 토픽은 유실 허용이 설계입니다. 아웃박스·스위퍼 **후보는 두 클래스**, `RequestMeetingAnalysisOnMeetingSettled`와 `RequestProjectSummaryOnKnowledgeChanged`입니다. 둘 다 커밋 뒤에 **인메모리 executor에 제출하는 것이 유일한 계기**라, 제출 거절·실행 중 실패·프로세스 소실 때 흔적 없이 누락될 수 있습니다. 지금은 코드를 바꾸지 않습니다. 시급한 것은 realtime 분리 때 **프로세스 경계를 넘는 이벤트**(f)입니다.

## (b) 사실 정정: 아웃박스는 이미 있습니다

- 흐름: `OutboxEventRepositoryImpl#save` → `OutboxEventSaved` → `OutboxCommitKick`(`core/.../outbox/application/`)이 커밋 직후 한 번 시도 → 놓치면 `OutboxPublishScheduler`(`api/.../outbox/presentation/scheduler/`)가 정본으로 줍니다. 한 건씩 `SKIP LOCKED`로 집고, 실패는 백오프 후 상한에서 `FAILED`로 격리합니다(`OutboxEvent#markFailed`).
- 디스패처마다 전송 방식이 다릅니다. `core/.../outbox/application/Destination.kt`의 큐 목적지(분석·프로젝트 분석·ai·outbound)로 `SqsMessageProducer`가 보내는 것이 대부분이지만, **`NoteAudioPurgeDispatcher`는 큐를 거치지 않고 S3의 노트 접두어를 직접 지웁니다**(클래스 KDoc). 장애 조사 때 이 차이를 구분해야 합니다.
- 아웃박스가 지키는 것은 **요청 행이 저장된 뒤의 전달**입니다. `CaptureMeetingAnalysisRequestHandler#capture`가 요청 행과 아웃박스 행을 한 트랜잭션에 쓰므로 계기가 살아 있으면 이후는 유실되지 않습니다. 구멍은 그 **앞**, 요청 행을 만드는 계기입니다.
- 기준표와 소스 사이에 어긋난 값은 없었습니다. 다만 `retry=MANUAL`은 부정확합니다. 계기별 대체 관계는 아래와 같이 **조건부**입니다.
  - 계기마다 부르는 핸들러 함수가 다릅니다(`RequestMeetingAnalysisOnMeetingSettled`의 `submit` 인자). 종료·봉인·run 완료·화자 분리 완료는 `request`, 보강 계기는 `requestEnrichment`, 관계 실패는 `retryRelations`입니다.
  - `twoPhase=false`(현재 기본, `AnalysisProperties`)에서는 `request` 계기들이 서로를 대신합니다. **요청 행이 없는 동안** 뒤따르는 계기가 다시 부릅니다.
  - `twoPhase=true`에서는 요청 A가 저장되면 `request`가 `ALREADY_REQUESTED`로 끝납니다(`RequestMeetingAnalysisHandler#request`). 그러면 **보강 계기와 관계 재요청 계기는 대체 불가**이고, 유실되면 요청 행이 있는 채로 담당·기한 보강 또는 관계 재요청이 안 돕니다. 이 경로는 스위퍼의 「요청 행 없음」 조건에 안 잡힙니다.

## (c) 리스너 결정표

SYNC는 **발행 스레드에서 동기 실행**이라는 뜻이고 트랜잭션 존재를 보장하지 않습니다. 발행 쪽에 트랜잭션이 있으면 그 안에서 같이 롤백되고, 없으면(예: 드레인 신호, 전사 핫패스) 원자성도 없습니다. 발행 tx 유무는 기준표 `publish` 줄이 원본입니다.

| 리스너 · 이벤트 | 모듈 | 실패 시 영향 / 재시도 | 결정 | realtime 분리 시 |
|---|---|---|---|---|
| AgentChatStreamPump · ContextClosed | api | 닫기 창 기록뿐 | 유지 SYNC | 프로세스별 이벤트, 영향 없음 |
| AgentChatStreamPump · LoadBalancerDraining | api | 같음 | 유지 SYNC | **끊김**: 발행처가 realtime `TranscriptionDrainScheduler`뿐 (f-2) |
| AppendWorkspaceInvitationNotification · InvitationCreated | core | 발행 tx 안이라 던지면 초대도 롤백(KDoc이 의도로 명시) | 유지 SYNC | 영향 없음(추정: 발행 진입이 api) |
| ApplyLateMeetingRelations · RelationChanged | core | 같은 tx·프로젝트 잠금, 실패 시 전체 롤백 | 유지 SYNC | 영향 없음(추정) |
| CreateDiarizationJobOnMeetingEnd · MeetingEnded | core | 종료와 같이 롤백, 중복은 유니크 제약이 막음 | 유지 SYNC | 영향 없음 |
| CreateDiarizationJobOnMeetingEnd · AudioSealed | core | 같음 | 유지 SYNC | **경계** (f-1) |
| DiarizationAssemblyKick · JobCreated | core | 신호만 잃음. `DiarizationScheduler`가 같은 실행기를 깨움 | 유지 AFTER_COMMIT | drainer 빈이 api 설정에 있어 (f-1)과 함께 정함 |
| NoteTopicEventListener · NoteTopicEvent | realtime | Valkey 발행 실패는 WARN 후 버림, 재시도 없음(KDoc·`runCatching`) | 설계상 유실 허용 | **끊김** (f-3) |
| NoteTopicSubscriptionInterceptor · LoadBalancerDraining / SessionDisconnect | realtime | 소켓 닫기 예약·구독 맵 정리뿐 | 유지 SYNC | 영향 없음 |
| RequestMeetingAnalysisOnMeetingSettled · 계기 여섯 | core(빈), executor는 api | 인메모리 제출. 거절은 WARN, **실행 중 DB 실패는 로그만 남기고 재예약 없음**, 재배포는 큐째 소실. 요청 행이 없으면 흐름은 「요청 전」으로 남아 사람이 재요청 | **스위퍼 후보** | **경계** (f-1) |
| RequestProjectSummaryOnKnowledgeChanged · KnowledgeChanged | core, executor는 api | 락 경합·큐 거절만 `retryLater`가 재제출. 그 밖의 예외와 프로세스 소실은 못 막음. 다음 변경 계기가 구제 | **스위퍼 후보**(우선순위 낮음) | 영향 없음(추정) |
| RevokeAgentDelegations / RevokeToolConnections · MembershipEnded | core | 멤버 삭제와 같은 tx·워크스페이스 락, 실패 시 전체 롤백. 커밋 뒤로 미루면 OAuth 콜백이 끼는 틈이 생김(KDoc) | 유지 SYNC | 영향 없음 |
| TranscriptAnalysisPublishScheduler · RunCompleted | api | kick 유실은 `tick`이 줌 | 유지 AFTER_COMMIT | 영향 없음 |
| OutboxCommitKick · OutboxEventSaved | core | 지름길, 놓치면 poller가 줌 | 유지 AFTER_COMMIT | 영향 없음(`@EnableAsync` 설정은 api 소속) |
| TranscriptionDrainScheduler · ContextClosed | realtime | 호출 스레드를 오래 막음. `@Order`로 채팅 펌프 뒤 고정 | 유지 SYNC | 펌프와 프로세스가 갈려 순서 의존이 사라짐 |
| TranscriptionStompController · SessionDisconnect | realtime | 전사 부착 해제 | 유지 SYNC | 영향 없음 |

**직접 `afterCommit`을 쓰는 곳도 한 건 봤습니다.** 에이전트 채팅의 종료 프레임(`SettleAgentChatTurnHandler#appendAfterCommit`)은 정산 커밋 뒤 Redis 쓰기가 실패하거나 프로세스가 죽으면 프레임이 없어집니다. 턴이 이미 terminal이라 워치독도 다시 쓰지 않습니다. 그러나 DB가 정본이고 리더가 DB 상태로 스트림을 닫는 복구 경로가 있어(`AgentChatStreamPump`, KDoc의 「재접속으로 닫힌다」) **유실 허용·DB 복구**로 판단하고 후보에 올리지 않습니다. 나머지 `afterCommit` 사용처는 지표·로그 헬퍼 계약(트랜잭션 밖이면 즉시 실행)이라 대상이 아닙니다.

## (d) realtime과 api가 이벤트로 이어지는 곳

```mermaid
flowchart LR
  subgraph RT[realtime 프로세스]
    SEAL[전사 봉인]
    DRAIN[드레인 스케줄러]
    TOPIC[노트 토픽 리스너]
  end
  subgraph API[api 프로세스]
    REQ[분석 요청 리스너]
    PUMP[채팅 스트림 펌프]
    RUN[run 반영 발행]
  end
  SEAL -->|1 AudioSealed| REQ
  DRAIN -->|2 LoadBalancerDraining| PUMP
  RUN -->|3 NoteTopicEvent| TOPIC
```

세 선은 지금 한 JVM의 `ApplicationEventPublisher`라 이어지지만 프로세스가 갈리면 모두 끊깁니다. 봉인 이벤트는 api에서도 납니다(`SettleTimedOutMeetingAudioScheduler` → `SettleTimedOutMeetingAudioHandler`). 그래서 1번 선은 **양쪽 프로세스에서** 옵니다.

## (e) 지금 바꾸지 않는 이유와 바꿀 기준

- 이유: 소실이 나도 흐름이 「요청 전」으로 남아 사람이 재요청할 수 있고(`RETRYABLE`), 요약은 다음 변경 계기가 구제합니다(`AnalysisDispatchExecutorConfig` 주석). 소실 창은 제출 전 종료뿐 아니라 **실행 중 DB 실패와 제출 거절**도 포함합니다. 길이를 숫자로 말할 실측은 없습니다(추정). 스위퍼는 주기 쿼리·상한·중복 요청을 새로 들입니다.
- **도입 기준 (임시 제안값이며 트래픽·허용 누락 수준으로 보정해야 합니다)**: 최근 14일에 「종료됐고 요청 행이 없는 노트」가 3건 이상이거나, 거절·실패 WARN/ERROR(`회의 분석 요청 전달 거절`, `회의 분석 자동 요청 실패`, `개념 요약 재요청 포기`, `개념 요약 요청 실패`)가 배포 시간대 밖에서 반복되거나, 지원 채널의 재요청 사례가 2건 이상일 때.
- **집계에서 빼는 정상 대기**: `UNSEALED_SESSION`·`DIARIZING`·`RUN_IN_PROGRESS`·`UNCOVERED`(`RequestMeetingAnalysisHandler#request`가 구분하는 사유), `NO_STARTER`·`LEGACY_RESULT`, 그리고 `analysis.auto-request=false`인 환경. 첫 단계는 코드가 아니라 이 조건을 뺀 일회성 SQL 집계입니다. 이 집계용 지표·로그는 찾지 못했습니다(추정: 없음).
- 스위퍼 스케치(도입 시):
  - 회의: 종료 후 유예가 지났고 상한 안인 노트 중 정상 대기를 뺀 것에 `request`를 부릅니다. `ALREADY_REQUESTED`는 노트 행 잠금으로 한 번만 보관됩니다. 요청 행이 이미 있는 `twoPhase` 경로는 별도 조건(요청 A 있음 + 화자 분리 성공 + 보강 요청 없음, 관계 실패 종결 + 재요청 없음)이 필요하고 각각 `requestEnrichment`·`retryRelations`를 부릅니다.
  - **요약은 멱등하지 않습니다.** `RequestProjectSummaryHandler#request`는 잠금 없이 판을 읽고(ponytail 주석이 명시), `CaptureProjectSummaryRequestHandler`의 중복 검사는 판이 아니라 requestId 기준입니다. 스위퍼 둘 또는 스위퍼와 이벤트가 같은 판을 동시에 읽으면 요청·아웃박스 행이 둘 생기고 먼저 접수된 쪽의 결과는 버려집니다. 요약 스위퍼는 단일 실행 보장(DB 잠금 또는 판 단위 선점)을 먼저 설계해야 하며, 그래서 후보 중 우선순위가 낮습니다.
  - 상한·비용: tick당 건수 상한, 주기는 분 단위, 후보당 기존 요청 경로의 읽기. 종료 시각 컬럼·인덱스 유무는 확인하지 못했습니다(추정: 마이그레이션이 필요할 수 있음).
- 계기를 아웃박스로 옮기는 안은 채택하지 않습니다. 요청할지는 원본을 읽어 정해지는 조건 판정이고 거절이 다수라, 저장할 「사실」이 계기 자체뿐입니다(추정).

## (f) realtime 분리 때 정할 순서

1. **봉인·종료 계기의 소유**: 봉인 이벤트는 realtime 스트림 경로와 api 타임아웃 정산 경로 **두 곳**에서 납니다. 이 이벤트의 동기 리스너는 분석 요청이 아니라 **화자 분리 잡 생성**(`CreateDiarizationJobOnMeetingEnd`)이기도 합니다. 종료 시 `audioRetained=false`여서 잡이 없다가 나중에 봉인되는 경우, 요청 스위퍼는 잡을 만들지 않습니다. 따라서 (가) 잡 생성 리스너를 봉인을 쓰는 프로세스마다 두고, 연쇄 이벤트를 받는 `DiarizationAssemblyKick`과 drainer 빈(api 설정 소속)의 배치도 같이 정하거나, (나) 잡 생성도 DB 조건 기반 스위퍼로 옮깁니다. 분석 요청 계기는 (e)의 스위퍼가 맡을 수 있지만 잡 생성은 별개 결정입니다. **가장 먼저 정합니다.**
2. **`LoadBalancerDrainingEvent` 출처**: api 채팅 펌프가 신호를 받을 길이 없어집니다. api가 ALB 상태를 직접 보거나(어댑터 `EcsTaskMetadataClient`는 realtime 소속) `ContextClosed`만 쓰는 퇴행을 받아들일지 정합니다.
3. **노트 토픽 발행 위치**: `NoteTopicRelay#publish`는 Valkey pub/sub이라 이미 프로세스를 넘지만 Redis·`NoteTopicMessage`·`NoteTopicMetrics`에 묶인 외부 어댑터입니다. 그대로 core로 옮기면 core에 Redis 의존이 들어가 `.claude/rules/modules.md`의 어댑터 배치 규칙(포트 구현은 쓰는 모듈이 둘 이상이면 `infra`)에 어긋납니다. 방향은 **core에 「노트 토픽 발행」 포트, 구현은 `infra`**이고 메시지·지표 타입의 소속도 같이 정합니다. 유실 허용은 유지합니다. 화면이 놓친 이벤트를 다시 읽어 복구하는지는 확인하지 못했습니다(추정).
4. 위 셋을 가른 뒤 `@Order`로 묶인 종료 리스너 순서와 기준표 `order` 줄을 갱신합니다(`EventListenerTimingBaselineTest`가 맞댑니다).
