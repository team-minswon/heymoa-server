# 검증 시나리오 Q1~Q18 기록표 — APP-956 (PRO-57-I47)

- 기준: docs `projects/PRO-57-…/docs/qa.md`. 시점은 **최종**(`api`·`realtime`·`persistence`·`infra`·`core` 분리 끝, 조립 모듈에는 `Application`·설정만 남음)
- 대상: 브랜치 `feat-app-956-final-check`(= 프로젝트 브랜치 `646820de`). 이동 전 = `origin/dev` = `c0c98a8a`([APP-942] #360, 프로젝트 시작 커밋)
- 전체 `./gradlew --no-daemon --console=plain clean spotlessCheck build` 세 번 통과(3m46s, 3m50s, 커밋 뒤 HEAD 에서 3m59s). 3072건, 실패·건너뜀 0. 세 번의 테스트 목록이 같다(`cmp`)
- 증거 원문은 `evidence/` 에, 명령은 `commands.md` 에 있다. **통과로 적은 것은 실제 실행했거나 아래 시험이 통과한 것**이고, 못 한 것은 「못 함」으로 적었다

## 요약

| ID | 결과 | 한 줄 증거 |
|---|---|---|
| Q1 | 통과 | `dev`(`c0c98a8a`)와 이 브랜치를 각각 `clean openapi3` — 두 해시 모두 같음 |
| Q2 | 통과(차이 3종, 모두 병합된 이슈의 의도된 변경) | 리스너 목록 `dev` 대비 66 vs 63줄. 새 리스너 1·`@Order` 표기 2·스캐너 이름 표기 — 처리 시점 변화 없음. **단, 독립인 리스너 둘의 실행 순서가 바뀐 것은 발견으로 따로 적음** |
| Q3 | 통과 | 영속 동작 고정 IT 21개 클래스 108건 통과 |
| Q4 | 통과 | SQL ↔ 도메인 동치 시험 2건 통과 |
| Q5a | 통과 | `compile-block.sh` 4방향 + realtime→조립 모듈 import 차단, 되돌린 뒤 통과. classpath 확인 |
| Q5b | 통과 | `compile-block.sh` api↔realtime 양방향 차단. `:realtime`·`:api` 의 프로젝트 의존은 `:core` 뿐 |
| Q6 | 통과 | 위반 import 3종을 넣어 규칙 테스트가 모두 실패, 되돌린 뒤 통과 |
| Q7 | 통과(차이 2건 설명, 발견 1건) | 컴파일러 옵션·로케일·힙·toolchain·kover·jar 경로가 모든 모듈에서 같음 |
| Q8 | 통과 | 인수 11개 클래스·WebSocket 계약 시험 전부 통과, `dev` 기준선 대비 사라진 이름 0 |
| Q9 | 통과(로컬 한정) | 이전→최종→이전→최종 4단계 모두 헬스·WS·Flyway 이상 없음. lab·ECS·실제 AWS 는 못 함 |
| Q10 | 통과 | 고정 JSON 시험 3건 + 직렬화 시험 6건, `asyncapi.yml` 해시 불변 |
| Q11 | 통과 | 엔티티 50개 이름 집합이 `dev` 와 같고 단일 jar 컨텍스트가 모든 IT 에서 기동 |
| Q12 | 통과(`asyncapi` CLI 검증은 못 함) | `AsyncApi*`·`*WebSocketDocsTest`·`ExposedEnumContractTest` 통과, 입력이 비면 실패하는 단언 포함 |
| Q13 | 통과 | `TranscriptionStreamHandlerTest` 56건(ACK 시험 포함) + 인수·STOMP 시험 |
| Q14 | 통과(차이 설명) | REST·STOMP·스케줄·풀·큐·조건부 설정은 0 차이. 빈 +27(테스트 지원 15 + 병합된 이슈의 포트 구현·핸들러 12) |
| Q15 | 통과 | `NoteTopicEventCoverageTest` 2건(빠진 구현체 이름을 내는 자체 시험 포함). 일부러 빼 보기는 안 함 |
| Q16 | 통과 | `RepoLayoutTest` 9건(수 합 단언·모듈 하나 빼면 실패·소스 0 이면 실패) |
| Q17 | 통과 | `ShutdownListenerOrderTest` 통과, 두 리스너 순서가 `@Order` 로 고정되고 이전과 같음 |
| Q18 | 통과 | `TranscriptionStompControllerApiTest` 10건(쿠키 없음·Origin·소유자) 조립 모듈에서 통과 |

## 시나리오별

### Q1 — 계약 산출물 A/B

| 대상 | openapi3.yml | asyncapi.yml |
|---|---|---|
| `dev` `c0c98a8a`(별도 워크트리, `contract.sh build`) | `2f7b0792…a7f276` | `56b8892c…b0a53` |
| 이 브랜치(`contract.sh build`) | `2f7b0792…a7f276` | `56b8892c…b0a53` |

`contract.sh compare` → `계약 산출물: 차이 없음`, 종료 코드 0(두 번: `dev` 실측 대비, `baseline/contract.sha256` 대비). 전체 해시는 `evidence/contract-*.sha256`.

### Q2 — 이벤트 처리 시점

`listeners.sh` 로 `dev` 소스(`SRC` 를 지정해 별도 워크트리를 읽음)와 이 브랜치를 맞댔다(`evidence/listeners.diff`). `dev` 쪽은 `baseline/listeners.txt` 와 줄 단위로 같다(63줄). 현재 66줄이고 차이는 아래 넷이다.

| 차이 | 원인 | 처리 시점이 바뀌었나 |
|---|---|---|
| `[listener] AppendWorkspaceInvitationNotificationOnInvitationCreated` 와 `[publish] CreateWorkspaceInvitationService#invoke event=WorkspaceInvitationCreatedEvent` 추가 | APP-957(#382) 초대 알림 이벤트화. 동기 `@EventListener`(발행 트랜잭션 안) | 의도한 변경. 서비스가 직접 부르던 것을 같은 스레드·같은 트랜잭션의 동기 리스너로 옮김 |
| `AgentChatStreamPump#onShutdown`·`TranscriptionDrainScheduler#onShutdown` 에 `order=@Order(…)` 표기 | 종료 리스너 순서를 `@Order` 로 고정(Q17) | 아니오. `inventory` 의 `ContextClosedEvent #1 펌프 / #2 드레인` 이 `dev` 와 같다(값만 `…647`/`…647` → `…646`/`…647`) |
| `afterCommit` 줄의 이름: `ProjectAnalysisLifecycleLog#captured` 가 `MeetingAnalysisLifecycleLog#lateCallback`·`#progressed` 로 | APP-990(#398)이 로그 클래스 함수에 `override` 를 붙여, 스캐너가 함수 이름을 붙이는 정규식이 다른 줄에 걸린 **스캐너 표기 차이** | 아니오. `afterCommit {` 호출은 `dev` 22개, 현재 22개로 같다 |
| `publishEvent` 호출 29 → 30 | 위 첫 번째(초대 이벤트) 하나 | 위와 같음 |

**발견 — 독립된 두 리스너의 실행 순서가 뒤바뀜.** `inventory` 의 `TranscriptAnalysisRunCompletedEvent` 는 `dev` 에서 `#1 RequestMeetingAnalysisOnMeetingSettled`, `#2 TranscriptAnalysisPublishScheduler` 였는데 지금은 반대다. 둘 다 `@TransactionalEventListener`(AFTER_COMMIT)이고 `@Order` 가 없어 빈 등록 순서(= 모듈로 갈린 클래스패스 스캔 순서)로 정해진다. 두 리스너는 서로의 결과를 쓰지 않는다 — 하나는 노트가 끝났을 때 분석 요청을 executor 에 넣고, 하나는 발행 스케줄러를 `taskScheduler` 에 얹는다 — 그래서 동작은 같다고 판단했다. `architecture.md` 의 「순서가 결과를 가르면 `@Order`」 기준에 걸리지 않아 고치지 않았다(코드 불변). 한 곳이라도 순서에 기대는 쪽이 생기면 `@Order` 를 걸어야 한다.

### Q3 — 영속 동작 고정 시험

전체 build 결과 XML: `*PersistenceBehaviorIT`(AgentChat 5·MeetingReview 11·DiarizationJob 4·Outbox 3·Transcription 10) 와 `*RepositoryIT`·`*RepositoryImplIT`(16개 클래스) 합 21개 클래스 108건 전부 통과(`test-results.sh gen` 목록에서 센 값). 엔티티 부재 검사는 `core` 소스에만 걸려 있다(`CoreEntityOpenTest`, `ModuleBoundaryRuleTest` 의 「공용 계층의 infra import」 — Q6).

### Q4 — SQL 규칙과 도메인 규칙 동치

- `CloseStaleTranscriptionSessionsServiceIT` — 「버려짐 판정은 SQL 과 도메인이 같다」 통과
- `TranscriptionPersistenceBehaviorIT` — 「회의 축 길이는 SQL 과 MeetingAxis 가 같은 입력에서 같은 값을 낸다」 통과

### Q5a·Q5b — 컴파일 차단

`docs/issues/APP-1003-api-sse-remaining-assembly-cleanup/compile-block.sh` 실행(`evidence/compile-block.log`):

```
차단 확인: api → realtime  (Importer.kt:3:26 Unresolved reference 'RealtimeOnly'.)
차단 확인: realtime → api  (Importer.kt:3:26 Unresolved reference 'ApiOnly'.)
차단 확인: . → api  (…)
차단 확인: . → realtime  (…)
되돌린 뒤 통과
```

추가로 `realtime` main 이 조립 모듈의 `com.heymoa.common.infra.clock.ClockConfig` 를 import 하면 `Unresolved reference` 로 실패했고(`evidence/realtime-to-root-compile.log`), 지운 뒤 `:realtime:compileKotlin` 이 통과했다. `./gradlew :<모듈>:dependencies --configuration compileClasspath` 의 `project :` 줄:

| 구성 | 프로젝트 의존 |
|---|---|
| `:api` compileClasspath | `:core` |
| `:realtime` compileClasspath | `:core` |
| 루트 compileClasspath | `:core` `:infra` `:persistence` (api·realtime 없음) |
| 루트 runtimeClasspath | `:api` `:core` `:infra` `:persistence` `:realtime` |

### Q6 — 같은 모듈 안 허용되지 않는 import

`rule-violation.sh`(`evidence/rule-violation.log`). 각 위반 파일은 끝나면 지웠고 `git status` 에 남지 않았다.

| 위반 | 막은 시험·규칙 |
|---|---|
| `core` `application` 이 `com.heymoa.common.infra.http.OutboundOutcome` import | `ModuleBoundaryRuleTest` 「공용 계층의 infra import」, 결과 XML 에 위반 파일 경로 출력 |
| `core` 의 `workspace.application` 이 `analysis.application` import | `BoundaryRuleTest` 실패, 위반 파일 출력 |
| `realtime` 이 `analysis.application.AddMeetingReviewItemService` import | `ModuleBoundaryRuleTest` 「realtime 금지 의존」 |
| 되돌린 뒤 | `ModuleBoundaryRuleTest`·`BoundaryRuleTest` 통과 |

### Q7 — 빌드 설정

`q7.init.gradle`(프로젝트마다 설정을 찍는다)을 `dev` 워크트리와 이 브랜치에서 돌려 맞댔다(`evidence/q7-base.txt`, `q7-now.txt`).

- **같다**: `freeCompilerArgs=[-Xannotation-default-target=param-property, -Xemit-jvm-type-annotations, -Xjsr305=strict]`, `jvmTarget=JVM_25`, toolchain 25, 테스트 `maxHeap=2g`·`LANG=LC_ALL=en_US.UTF-8`·JUnit Platform, kover 제외 `Application`·`ApplicationKt`·Querydsl `Generated`, `bootJar=./build/libs/heymoa-server-0.0.1-SNAPSHOT.jar`, `openapi3` 산출물 `build/api-spec` — 루트와 **5개 모듈 전부**
- `kotlin-spring`(plugin `spring`): 루트·core·infra·api·persistence·realtime 모두 적용
- `jpa`·`allOpen` 의 JPA 애너테이션: 엔티티를 가진 `persistence` 와 **루트**
- **차이 2건(설명됨)**:
  1. kover 제외에 `com.heymoa.support.**` 가 모든 프로젝트에 더해졌다 — APP-955(#404) 테스트 지원 코드 분리가 testFixtures 지원 클래스를 커버리지에서 뺀 것
  2. `restdocs-api-spec` 플러그인과 `openapi3` 확장이 루트에서 `api` 로 옮겨졌고, 루트의 `openapi3` 는 `Copy` 태스크가 됨(APP-965) — 산출물 경로는 같다
- **발견**: qa.md 는 「JPA·allopen 이 엔티티를 가진 모듈에만」이라고 적었는데, 루트도 `heymoa.persistence-conventions` 를 붙이고 있다(`build.gradle.kts` 7행). 루트에는 엔티티가 없다(`@Entity` 는 `persistence` 에만). `dev` 의 루트도 같은 설정이었고 동작에는 영향이 없다 — 이 이슈는 코드·빌드 설정 불변이라 고치지 않았고, 정리하려면 후속에서 루트의 플러그인을 떼고 `:test` 가 통과하는지 보면 된다

### Q8 — 단일 jar 인수·WebSocket 계약

| 시험 | 결과 |
|---|---|
| 인수 11개 클래스(`TranscriptionAcceptanceTest` 2·`AgentChatAcceptanceTest` 6·`DiarizationAcceptanceTest` 2·`ProposalRecoveryAcceptanceTest` 5·`ProposalDeliveryAcceptanceTest` 2·`ToolIntegrationAcceptanceTest` 2·`WorkspaceMembershipAcceptanceTest` 3 외 4) | 26건 통과 |
| `AsyncApiContractTest` 5·`AsyncApiMessageCoverageTest` 8·`NoteTopicWebSocketDocsTest` 4·`TranscriptionWebSocketDocsTest` 5 | 통과 |
| 전체 목록 대조 | `dev` 기준선(2924건) 대비 **사라진 이름 0**. 기준에만 있는 19줄은 이름이 같고 클래스(패키지)만 옮겨진 지표 시험(`evidence/test-list-moved.txt`). 현재 3072건·실패 0 |
| 프로젝트 도중 기준(`base-tests.txt` 3024건) 대비 | 기준에만 있는 5건: JPA 변경 감지 시험 4건(APP-976·978·983 이 엔티티/도메인을 나누면서 가정이 사라짐)과 `ModuleBoundaryRuleTest` 「공용 계층 infra import」 허용 목록 규칙 1건(APP-950 이 마지막 줄을 지움). 모두 이미 병합된 이슈의 의도된 변경이며 이 이슈가 지운 것은 없다 |
| `test-results.sh compare` | 직전 build(`956-tests.txt`)와 `차이 없음 (3062건)`, 불안정 클래스는 양쪽에서 뺌 |

### Q9 — 롤백 리허설

`rollback-rehearsal.md` 에 있다. 로컬 Docker 로 이전→최종→이전→최종 4단계 모두 통과.

### Q10 — 노트 토픽 메시지 호환

`NoteTopicMessageWireFixtureTest` 3건(고정 파일을 읽으면 이벤트 표본과 같은 객체 · 한 줄씩 대응 · 신 코드 직렬화가 고정 파일과 글자까지 같다) + `NoteTopicMessageSerdeTest` 6건 통과. `asyncapi.yml` 해시 불변(Q1).

### Q11 — 단일 jar 기동·엔티티 목록

- 엔티티: `@Entity` 클래스를 `dev` 와 이 브랜치에서 세어 이름을 맞댔다(`*Entity` 접미어·`AuditableEntity→AuditableJpaEntity`·`MeetingReviewItemRecord→MeetingReviewItemEntity` 를 정규화) — 둘 다 50개, 차이 0
- 기동·JPQL 검증: 서버 전체 컨텍스트를 띄우는 모든 `*IT`·`*ApiTest`·`*AcceptanceTest` 와 `ContextInventoryIT` 통과, 로컬 컨테이너 4단계 기동(Q9)에서 `Started ApplicationKt` 와 오류 0

### Q12 — 계약 시험이 모듈 구조와 무관하게 대상을 찾는가

`realtime` 의 `AsyncApiContractTest` 5·`AsyncApiMessageCoverageTest` 8·`NoteTopicWebSocketDocsTest` 4·`TranscriptionWebSocketDocsTest` 5, `api` 의 `ExposedEnumContractTest` 1 통과. 입력이 빠지면 실패하는 단언(`RepoLayoutTest` 「소스가 없으면 실패한다」·「없는 파일을 읽으면 실패한다」)이 같이 돈다. **못 한 것**: `npx @asyncapi/cli validate asyncapi.yml`(AGENTS.md 의 수동 검증) — npm 패키지를 내려받아야 해서 실행하지 않았다. `asyncapi.yml` 은 해시가 `dev` 와 같으므로 이 프로젝트가 바꾼 것이 아니다.

### Q13 — ACK 불변식

`TranscriptionStreamHandlerTest`(`realtime`, 56건) 중 ACK 를 직접 단언하는 시험: 「S3 에 올라간 조각만 순서대로 ACK 하고 실패한 조각을 건너뛰지 않는다」·「업체가 매달려도 ACK 는 늦지 않는다」·「ACK 는 앞에서부터 빈칸 없이 이어진 구간까지만 하고…」·「못 올린 것이 상한을 넘으면 버린 구간을 ACK 로 건너지 않고…」·「업체에 붙지 못해도 소리는 저장되고 ACK 가 나간다」·「회의가 다른 곳에서 끝났는데 받은 조각을 다 저장하지 못했으면 completed 를 보내지 않는다」. `TranscriptionStreamHandlerHandoverTest` 37건, 조립 모듈의 `TranscriptionAcceptanceTest` 2건·`TranscriptionStompControllerApiTest` 10건도 통과.

### Q14 — 컨텍스트 인벤토리

`inventory.sh compare`(종료 코드 1, 차이 출력: `evidence/inventory-vs-baseline.diff`)와 전체 build 가 쓴 `build/baseline/inventory.txt` 가 바이트 단위로 같다(`cmp`).

| 섹션 | 기준 | 현재 | 차이 |
|---|---|---|---|
| rest | 113 | 113 | 0 |
| stomp | 6 | 6 | 0 |
| scheduled | 13 | 13 | 0 (비어 있지 않음) |
| pools | 16 | 16 | 0 |
| sqs-listeners / sqs-declared | 0 / 1 | 0 / 1 | 0 |
| conditional | 17 | 17 | 0 |
| event-listeners | 20 | 21 | Q2 의 세 가지: 초대 알림 리스너 +1, `@Order` 표기, `TranscriptAnalysisRunCompletedEvent` 순서 |
| beans | 1268 | 1295 | 빠진 이름 0(`*Properties` 13개는 빈 이름이 같고 패키지가 `shared.infra` 로 바뀐 것). **+27** |

`+27` 의 내역(모두 이름으로 첫 도입 커밋을 추적함):

- 테스트 지원 `*Store` 15개 — `persistence` testFixtures(APP-978 외 영속 분리 이슈들). 서버 전체 컨텍스트가 `com.heymoa.support` 를 스캔하는 테스트 클래스패스에서만 보인다
- 병합된 이슈가 더한 운영 빈 12개: `InvitationPendingHandler`(APP-997 영속 분리 6), `AppendWorkspaceInvitationNotificationOnInvitationCreated`·`DesktopConnectionAdapter`(APP-957), `GuestLinkNoteAdapter`·`GuestLinkSpeakerAdapter`(APP-967 포트), `AnalysisRequestNoteDeletionContributor`(APP-943), `ProjectKnowledgeReaderImpl`·`RecordExpiredProjectAnalysisRequestsHandler`(APP-952), `ProjectReaderImpl`(APP-994), `MeetingReviewItemJpaRepository` + 그 Spring Data 조각 2개(`RepositoryComposition`·`PropertiesBasedNamedQueries`)(APP-983)

이 이슈의 지시문은 「InvitationPendingHandler 와 테스트 지원 빈」만 언급했는데, 실제로는 위 12개가 더 있다. 모두 후방 의존 해소·영속 분리가 포트와 구현을 가르면서 생긴 것이라 누락이 아니라 늘어난 것이다.

### Q15 — 노트 토픽 이벤트 구현체 전수

`NoteTopicEventCoverageTest` 2건 통과: 「전부 변환부에 있다」·「변환부에서 빠진 구현체의 이름을 낸다 — 간접 구현도 잇고 매개변수 타입은 세지 않는다」(후자가 일부러 뺐을 때의 실패 메시지를 검증하는 자체 시험). 변환부에서 실제 구현체를 빼 보는 주입은 하지 않았다.

### Q16 — 규칙 테스트의 소스 수

`RepoLayoutTest` 9건 통과: 「돌려준 main 소스 수가 모듈별 `src/main/kotlin` 의 git 추적 파일 수의 합과 같다」·「모듈 목록에서 소스를 가진 모듈을 하나 빼면 소스 수 단언이 실패한다」·「소스가 없으면 실패한다」.

### Q17 — 종료 리스너 순서

`ShutdownListenerOrderTest` 통과(「컨텍스트가 닫히면 종료 드레인이 돌 때 채팅 펌프의 종료 창 예약이 이미 끝나 있다」). `inventory`: `ContextClosedEvent #1 AgentChatStreamPump#onShutdown order=2147483646`, `#2 TranscriptionDrainScheduler#onShutdown order=2147483647` — `dev` 도 `#1` 펌프 `#2` 드레인이라 순서가 같고, 지금은 `@Order` 로 고정됐다.

### Q18 — STOMP 핸드셰이크 인증

조립 모듈의 `TranscriptionStompControllerApiTest` 10건 통과(「인증 쿠키가 없으면 STOMP handshake를 거부한다」·「허용되지 않은 Origin은 …」·「다른 워크스페이스 사용자의 세션 연결을 거부한다」…). 이 시험은 `realtime` 으로 옮기지 않았다. 컨테이너에서도 `ws-check.py` 로 쿠키 없음 401 / 쿠키 있음 101 + `CONNECTED` 를 4단계 모두 확인했다(Q9).
