# APP-1006 이벤트 리스너 처리 시점 결정표 (코드 변경 없음)

- 기준: `src/test/resources/baseline/event-listener-timing.txt`(APP-969)를 **소스로 다시 읽어** 맞댔습니다. 경로는 모두 모듈 루트 기준이고 줄 번호는 `origin/dev` `32f15a4f2` 입니다.
- 확인하지 못한 것은 「추정」으로 적었습니다.

## 결론

리스너 23개 중 **12개는 SYNC로 유지**, 3개는 AFTER_COMMIT으로 유지(재시도 경로가 있음), 1개는 유실 허용이 설계입니다. 아웃박스·스위퍼 후보는 **`RequestMeetingAnalysisOnMeetingSettled`(6줄)와 `RequestProjectSummaryOnKnowledgeChanged`(1줄)** 입니다. 둘 다 커밋 뒤에 **인메모리 executor에 제출**하는 것이 유일한 계기라, 제출 뒤 실행 전에 프로세스가 죽으면 흔적이 없습니다. 다만 지금 코드는 바꾸지 않습니다. 유실이 실제로 일어나는지 아직 증거가 없고, 아래 (e)의 기준이 채워지면 스위퍼를 도입합니다. 진짜 시급한 일은 **realtime 분리 때 프로세스 경계를 넘는 이벤트 3종**(f)입니다.

## (b) 사실 정정: 아웃박스는 이미 있습니다

- 흐름: 저장 `OutboxEventRepositoryImpl#save`가 `OutboxEventSaved`를 발행(기준표 publish 줄) → `OutboxCommitKick`(`core/.../outbox/application/OutboxCommitKick.kt:30-31`, `@Async`+AFTER_COMMIT)이 즉시 한 번 시도 → 놓치면 `OutboxPublishScheduler#publish`(`api/.../outbox/presentation/scheduler/OutboxPublishScheduler.kt:25-29`, 기본 10초)가 정본으로 줍습니다. `PublishOutboxHandler#publishNext`는 `SKIP LOCKED`로 한 건씩 집고, 실패하면 `markFailed`가 백오프하다 상한에서 `FAILED`로 격리합니다(`core/.../outbox/domain/OutboxEvent.kt:77-86`).
- 목적지: `Destination.kt`의 `outbound`·`ai`·`analysis`·`project-analysis`. 디스패처는 `InvitationEmail`(outbound)·`NoteDeleted`/`NoteAudioPurge`(ai)·`MeetingAnalysisRequested`(analysis)·`ProjectAnalysisRequested`(project-analysis) 다섯입니다. 전송은 `SqsMessageProducer#send`(`api/.../outbox/infra/sqs/SqsMessageProducer.kt`).
- 따라서 이슈 제목의 「아웃박스가 없다」는 틀립니다. 아웃박스가 지키는 것은 **요청 행이 이미 저장된 뒤의 ai 전달**입니다. 남은 구멍은 그 **앞**, 요청 행을 만드는 계기(리스너)입니다. `CaptureMeetingAnalysisRequestHandler#capture`(`core/.../analysis/application/CaptureMeetingAnalysisRequestHandler.kt:110-126`)가 요청 행과 아웃박스 행을 한 트랜잭션에 쓰므로, 계기만 살아 있으면 이후는 유실되지 않습니다.
- 기준표와 소스가 어긋난 곳은 찾지 못했습니다. 다만 `retry=MANUAL`은 정확하지 않습니다. 계기가 여섯이라 한 계기가 유실돼도 **뒤따르는 다른 계기가 같은 멱등 `request`를 다시 부릅니다**(`RequestMeetingAnalysisHandler.kt:41-66`). 사람 재요청은 마지막 계기가 사라졌을 때의 최후 수단입니다(`RETRYABLE`=분석 실패·요청 전, `CaptureMeetingAnalysisRequestHandler.kt:131`, 노트 행 잠금 `:62,:87`).

## (c) 리스너 결정표

시점 약어: SYNC=발행 트랜잭션 안, AC=AFTER_COMMIT. 모듈은 현재 소스 위치입니다.

| # | 리스너 · 이벤트 | 모듈 | 시점 | 실패 시 영향 / 재시도 | 결정 | realtime 분리 시 |
|---|---|---|---|---|---|---|
| 1 | AgentChatStreamPump · ContextClosed (`:96`) | api | SYNC | 닫기 창 기록뿐, 실패해도 서비스 영향 없음 | 유지 SYNC | 프로세스별 이벤트라 영향 없음 |
| 2 | AgentChatStreamPump · LoadBalancerDraining (`:83`) | api | SYNC | 같음 | 유지 SYNC | **끊김**: 발행처가 realtime `TranscriptionDrainScheduler#run`(`:67`)뿐이라 api는 신호를 못 받음 (f-2) |
| 3 | AppendWorkspaceInvitationNotification · InvitationCreated (`:15`) | core | SYNC | 던지면 초대도 롤백(KDoc이 의도로 명시) | 유지 SYNC | 발행 `CreateWorkspaceInvitationService`가 core, 호출 진입은 api(추정)라 영향 없음 |
| 4 | ApplyLateMeetingRelations · RelationChanged (`:38`) | core | SYNC | 같은 트랜잭션에서 프로젝트 잠금, 실패 시 전체 롤백 | 유지 SYNC | 발행 `AppendRelationEventsService`(core)의 호출 진입을 확인하지 못함, 영향 없음(추정) |
| 5 | CreateDiarizationJobOnMeetingEnd · MeetingEnded (`:34`) | core | SYNC | 롤백되면 종료도 롤백, 잡 중복은 `uk_diarization_jobs_note`가 막음 | 유지 SYNC | 영향 없음(`EndMeetingService`는 core, REST 진입은 api라는 추정) |
| 6 | CreateDiarizationJobOnMeetingEnd · AudioSealed (`:37`) | core | SYNC | 같음. 봉인 쪽 발행처가 `TranscriptionSessionLifecycleHandler`(`:255,:296`)이고 realtime의 스트림 핸들러가 부름 | 유지 SYNC | **경계**: 봉인이 realtime에서 나면 리스너가 그 프로세스에 있어야 함 (f-1) |
| 7 | DiarizationAssemblyKick · DiarizationJobCreated (`:22`) | core | AC | 신호만 잃음. `DiarizationScheduler#run`(`api/.../DiarizationScheduler.kt:19`)이 같은 실행기를 깨움 | 유지 AC | 영향 없음 |
| 8 | NoteTopicEventListener · NoteTopicEvent (`realtime/.../NoteTopicEventListener.kt:25`) | realtime | AC+fallback | Valkey 발행 실패는 `runCatching`으로 WARN 후 버림. 재시도 NONE | 설계상 유실 허용 | **끊김**: 이벤트는 api·core 코드가 내는데 리스너·`NoteTopicRelay`는 realtime 안 (f-3) |
| 9 | NoteTopicSubscriptionInterceptor · LoadBalancerDraining (`:132`) | realtime | SYNC | 구독 소켓 닫기 예약뿐 | 유지 SYNC | 발행처와 같은 프로세스, 영향 없음 |
| 10 | NoteTopicSubscriptionInterceptor · SessionDisconnect (`:142`) | realtime | SYNC | 구독 맵 정리뿐 | 유지 SYNC | 영향 없음 |
| 11-16 | RequestMeetingAnalysisOnMeetingSettled · MeetingEnded / AudioSealed / DiarizationCompleted / RequestCaptured / RelationsFailed / RunCompleted (`:37-64`) | core(빈), executor는 api | AC | `submit`이 `ANALYSIS_DISPATCH_EXECUTOR`(2스레드, 큐 100, `api/.../AnalysisDispatchExecutorConfig.kt`)에 인메모리 제출. 거절 시 WARN만, 재배포·크래시 시 큐째 소실(`:34-36` 주석이 의도로 명시). 요청 행이 없어 흐름은 「요청 전」으로 남음 | **아웃박스·스위퍼 후보** | **경계**: 빈이 api의 executor 빈에 의존하고 `NoteAudioSealed`는 realtime에서 남 (f-1) |
| 17 | RequestProjectSummaryOnKnowledgeChanged · KnowledgeChanged (`:35`) | core, executor는 api | AC | 락 경합·큐 거절은 `retryLater`가 최대 `summaryRedispatchRounds`(3)회 재제출(`:66-93`). **프로세스 소실은 못 막음** | **스위퍼 후보**(우선순위 낮음) | 발행처가 core 서비스들이고 진입은 REST(api)라는 추정, 영향 없음 |
| 18 | RevokeAgentDelegations · MembershipEnded (`:23`) | core | SYNC | 멤버 삭제와 같은 트랜잭션·워크스페이스 락. 실패 시 전체 롤백 | 유지 SYNC | 영향 없음 |
| 19 | RevokeToolConnections · MembershipEnded (`:21`) | core | SYNC | 같음. 커밋 뒤로 미루면 OAuth 콜백이 끼어드는 틈이 생김(KDoc) | 유지 SYNC | 영향 없음 |
| 20 | TranscriptAnalysisPublishScheduler · RunCompleted (`:42`) | api | AC | kick 유실 시 `tick`(`:39`)이 줌 | 유지 AC | 영향 없음 |
| 21 | OutboxCommitKick · OutboxEventSaved | core | AC+Async | 지름길, 놓치면 poller가 줌 | 유지 AC | 영향 없음. 단 `@EnableAsync` 설정은 api(`OutboxKickExecutorConfig`)에 있음 |
| 22 | TranscriptionDrainScheduler · ContextClosed (`:99`) | realtime | SYNC | 최대 25초 블로킹, `@Order`로 1번 뒤 고정 | 유지 SYNC | 1번과의 순서 의존이 사라짐(같은 프로세스가 아니게 됨) |
| 23 | TranscriptionStompController · SessionDisconnect (`:229`) | realtime | SYNC | 전사 부착 해제 | 유지 SYNC | 영향 없음 |

(11-16은 기준표 listener 줄 6개를 한 행으로 묶었고, 합치면 23줄입니다.)

## (d) realtime이 api와 이벤트로 이어지는 곳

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

세 선은 지금 한 JVM의 `ApplicationEventPublisher`라 이어지지만, 프로세스가 갈리면 **모두 끊깁니다**(발행처·리스너 위치는 (c)의 6·2·8행).

## (e) 지금 바꾸지 않는 이유와 바꿀 기준

- 이유: 소실 창은 「커밋 직후 ~ executor 실행」(수 ms~수 초)이고, 소실돼도 흐름이 「요청 전」으로 남아 **사람이 재요청할 수 있으며**(같은 노트에 계기가 여럿이라 대개 다른 계기가 구제), 요약은 다음 변경 계기가 구제합니다(`AnalysisDispatchExecutorConfig` 주석). 반면 스위퍼는 주기 쿼리·상한·중복 요청 위험을 새로 들입니다.
- **기준(제안)**: 아래 중 하나가 충족되면 스위퍼 이슈를 엽니다.
  1. 최근 14일 안에 `ENDED`인데 요청 행이 없는 노트가 정상 사유(`NO_STARTER`·`LEGACY_RESULT`·화자 분리 실패)를 빼고 3건 이상.
  2. `회의 분석 요청 전달 거절`·`개념 요약 재요청 포기` WARN이 배포 시간대가 아닌 때 반복.
  3. 사용자 재요청으로 푼 「요청 전」 사례가 지원 채널에 2건 이상.
- 먼저 할 일은 코드가 아니라 **위 1번의 일회성 SQL 집계**입니다. 요청 행이 없는 종료 노트를 세는 전용 지표·로그는 소스에서 찾지 못했습니다(추정: 없음).
- 스위퍼 스케치(도입 시):
  - 조건: 회의 — 종료 후 유예(예: 5분)가 지났고 상한(예: 24시간) 안이며 요청 행이 없는 노트. 요약 — 프로젝트의 `descriptionRevision`·`approvalVersion`이 마지막 요청 판보다 앞선 것.
  - 멱등성: 기존 `RequestMeetingAnalysisHandler#request`와 `RequestProjectSummaryHandler#request`를 그대로 부릅니다. 둘 다 이미 요청했으면 null을 돌려주고 회의 쪽은 `automatic`의 노트 행 잠금(`CaptureMeetingAnalysisRequestHandler.kt:62`)이 한 번만 보관하게 합니다.
  - 상한: tick당 N건(예: 50), 주기 1~5분, 판정 불가 사유(`NO_STARTER` 등)는 상한 시간이 지나면 후보에서 빠지게 해 매 tick 재조회를 막습니다.
  - 비용: 인덱스 하나 탄 조회 1회/tick + 후보당 기존 요청 경로의 읽기. 종료 시각 컬럼과 인덱스가 있는지는 확인하지 못했습니다(추정: 마이그레이션 필요할 수 있음).
- 아웃박스로 계기를 옮기는 안(이벤트마다 `OutboxEvent`를 쓰고 디스패처가 `request`를 부름)은 채택하지 않습니다. 요청할지 말지가 원본 읽기로 정해지는 조건 판정이라, 저장해 둘 「사실」이 계기 자체뿐이고 거절이 다수입니다. 스위퍼가 더 싸다고 판단했습니다(추정).

## (f) realtime 분리 때 정할 순서

1. **봉인·종료 계기의 소유 프로세스**: `NoteAudioSealedAfterMeetingEndEvent`(c의 6행)는 realtime에서 나고 리스너 5·6행의 빈이 core에 있어도 11-16행이 api 전용 executor를 요구합니다. 선택지는 (가) 봉인 사실을 DB에 두고 api가 읽는 스위퍼를 이 계기 대신 쓰기, (나) 아웃박스에 이벤트 한 종류 추가. (e)의 스위퍼가 이 경계를 같이 덮으면 (가)가 최소입니다. **가장 먼저 정합니다.**
2. **`LoadBalancerDrainingEvent` 출처**: api의 채팅 펌프(2행)는 신호를 받을 길이 없어집니다. api가 ALB 상태를 직접 보거나(`EcsTaskMetadataClient`는 realtime 소속) 신호 없이 `ContextClosed`만 쓰는 퇴행을 받아들일지 정합니다.
3. **노트 토픽 발행 위치**: `NoteTopicRelay#publish`가 Valkey pub/sub이라 이미 프로세스를 넘습니다. 리스너(8행)만 api에서도 도는 형태(릴레이 발행부를 core로 이동)가 가장 작은 변경입니다. 유실 허용은 유지합니다. 화면이 놓친 이벤트를 다시 읽어 복구하는지는 확인하지 못했습니다(추정).
4. 위 셋을 가른 뒤에 `@Order`로 묶인 1·22행 순서 의존과 기준표 `order` 줄을 갱신합니다(`EventListenerTimingBaselineTest`가 줄 단위로 맞댑니다).
