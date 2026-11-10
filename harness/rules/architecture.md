# 레이어와 엔티티

## 루트 프로젝트가 조립 모듈입니다

`bootJar`·`openapi3` 산출물 경로·커버리지 리포트를 만드는 곳은 루트 프로젝트 하나입니다(`openapi3` 의 스니펫·생성·정규화는 `api` 모듈이 하고 루트가 산출물을 복사합니다). 소스를 새 폴더로 옮겨
조립 모듈을 따로 만들지 않습니다 — 경로가 한꺼번에 바뀌면 병행 브랜치의 새 파일이 컴파일에서 조용히 빠집니다.

- 모듈은 루트 **아래 하위 폴더**로 두고 `settings.gradle.kts` 에 `include` 로 선언합니다. 루트 `dependencies {}` 가 모든 모듈을 의존합니다.
- 모듈을 늘려도 `deploy/app/Dockerfile` 의 builder 는 고치지 않습니다. 소스를 컨텍스트째 복사(`COPY . .`)하고, 빌드 산출물은 `.dockerignore` 의 `**/build` 가 걸러냅니다. 폴더를 줄마다 적는 복사로 되돌리지 마세요.
- jar 이름·위치(`build/libs/heymoa-server-0.0.1-SNAPSHOT.jar`)와 계약 산출물 경로는 고정입니다. Dockerfile·CI 는 소스·모듈 위치를 가리키는 줄만 고칩니다.

### 모듈 의존 방향 (APP-1000)

하위 모듈은 `core` `persistence` `infra` `api` `realtime` 다섯입니다. 지금 소스가 있는 것은 `core` · `persistence` · `realtime` · `api` · `infra` 입니다(`core` = APP-973: realtime 이 쓰는 커널 — 노트·전사·워크스페이스 멤버십의 `domain`·`application` 과 `shared`·감사 기반 클래스. APP-951: `shared` 나머지와 workspace·user·outbox·notification·auth·integration 의 `domain`·`application`. APP-958: note·transcription·diarization·proposal 의 `domain`·`application` 중 realtime 소속이 아닌 것 — 회의 생애주기 경계(note·transcription 한 단위)는 같은 core 안에 있습니다. APP-963: analysis·project·agentchat·agentcontext·agentdelegation 의 `domain`·`application`. `persistence` = APP-989: 모든 도메인의 `infra/persistence`(Repository·Dao 구현·Querydsl)와 `JpaConfig`(`@EnableJpaAuditing`)·`QuerydslConfig`. 영속 구현은 모두 여기 있어 다른 도메인의 Q 클래스를 조인해도 `BoundaryRuleTest` 가 세지 않습니다. `realtime` = APP-995·APP-1001: 노트 토픽, 전사 STOMP 설정·컨트롤러, 스트림 런타임(`TranscriptionStreamHandler`·`ChunkRouter`·`HandoverSender`·`HandoverReceiver`·`UtteranceWriter` …), 리스·드레인 스케줄러와 리스 전용 풀 설정, Soniox 클라이언트, ECS 메타데이터 클라이언트). `api`·`infra` = APP-990: 외부 어댑터. 사용하는 모듈로 갈랐습니다 — api 만 쓰는 것(ai 클라이언트·Redis 스트림·SQS·SES·pyannote·ffmpeg·JWT·연동 클라이언트·OAuth 인가 저장소·실행기와 스케줄러 설정·수명주기 로그)은 `api`, realtime 소속 코드와 그 밖이 함께 쓰는 S3 오디오 저장소는 `infra`, 둘 이상이 import 하는 공용 구성(아웃바운드 HTTP 로깅·MDC 데코레이터)은 `core` 입니다. APP-998: 큐 소비자(`SqsMessageListener`)와 `@Scheduled` 어댑터(`presentation/scheduler`·`presentation/consumer`)는 realtime 소속(리스·드레인·노트 토픽)만 빼고 `api` 에 있습니다. 기본 스케줄러 풀(`SchedulingConfig`)과 시계(`ClockConfig`)는 둘이 함께 쓰는 빈 설정이라 조립 모듈에 남습니다. APP-982: 모든 컨트롤러가 쓰는 `common/presentation/api`(응답 봉투 `AppResponse`·전역 예외 핸들러·검증 애너테이션·`MdcRequestFilter`·보안 체인 `SecurityConfig`(@Order 0·1·4)와 OAuth2 로그인), 그 보안 설정이 import 하는 `auth/presentation/api`(인증 컨트롤러·쿠키·데스크톱 핸들러·DTO), `AuthSessionResponse` 가 쓰는 `CurrentUserInfoResponse` 는 `api` 에 있습니다. APP-1002: note·proposal·analysis·workspace 의 `presentation/api`(컨트롤러·요청·응답 DTO)도 `api` 에 있습니다. APP-1003: 나머지 컨트롤러(채팅 SSE 와 스트림 펌프 `AgentChatStreamPump`·agentcontext·integration·diarization·notification·project·user·전사 REST)와 DTO, 큐 소비자 `InvitationEmailConsumer`(SES 예외를 직접 잡아 core 로 못 가므로 api 소속)도 `api` 에 있어, 조립 모듈에는 `Application` 과 설정 클래스(`ClockConfig`·`SchedulingConfig`)만 남습니다. APP-987: 외부 에이전트 연결의 `agentdelegation/presentation` 중 `api`(위임·동의 컨트롤러)·`mcp`(MCP 서버·도구·보안 체인 @Order 2)·`oauth`(인가 서버 보안 체인 @Order 3·필터·토큰 엔드포인트 핸들러)도 `api` 에 있습니다. 체인 순서(0 actuator·1 `/internal/**`·2 `/mcp`·3 에이전트 OAuth·4 any)와 자동 구성 제외는 `@Order`·`application.yml` 이 정하므로 모듈이 갈려도 같습니다. **`api` 와 `realtime` 은 `infra`·`persistence` 를 의존하지 않고, 그 구현은 조립 모듈만 모읍니다.** 모듈로 간 파일도 패키지는 그대로이고 모듈 폴더 아래 `src/main/kotlin/com/heymoa/…` 에 같은 경로로 놓입니다. 의존은 각 모듈의 `build.gradle.kts` 가 정하고, 어긴 import 는 컴파일 오류입니다.

| 모듈 | 의존하는 것 | 의존하면 안 되는 것 |
|---|---|---|
| `core` | 없음 | 나머지 전부 |
| `persistence`·`infra`·`api`·`realtime` | `core` 만 | 서로, 그리고 조립 모듈 |
| 조립 모듈(루트) | `core`·`persistence`·`infra` 는 컴파일 의존, `api`·`realtime` 은 **`runtimeOnly`**(main 소스가 import 하면 컴파일 오류). 조립 test 소스는 `testImplementation` 으로 본다 | — |

- **`api` 와 `realtime` 이 서로를 모르는 것이 이 구조의 목적입니다.** 둘 사이에 공유할 것이 생기면 `core` 로 내립니다. 일부러 import 해 컴파일이 막는지 보는 절차는 `docs/issues/APP-1003-api-sse-remaining-assembly-cleanup/compile-block.sh`(api↔realtime 양방향, 조립 main → api·realtime) 입니다.
- 모듈마다 `heymoa.kotlin-conventions` 를 붙입니다(컴파일러 옵션·toolchain·포맷·테스트 환경·커버리지·`kotlin-spring`). 엔티티를 가진 모듈(`persistence`)만 `heymoa.persistence-conventions` 도 붙입니다. 새 모듈을 늘릴 때 설정을 복사하지 말고 규약 플러그인을 붙입니다.
- **빈이 있는 모듈에 `kotlin-spring` 이 빠지면 컴파일은 되고 기동에서 실패합니다.** 규약 플러그인이 모든 모듈에 걸어 두므로 지우지 마세요.
- Q 타입은 엔티티가 있는 모듈의 KSP 가 만듭니다. `@QueryProjection` 투영 DTO 는 `persistence` 에 두고 `core` 의 포트는 그것을 모르는 일반 타입을 돌려줍니다.
- `core` 는 JPA·Hibernate·Querydsl·Spring Data 를 의존하지 않고 영속 규약 플러그인도 붙이지 않습니다(I46, APP-950). 영속이 필요한 것은 `persistence` 로 옮깁니다. TSID(`io.hypersistence.tsid.TSID`)는 영속 유틸이 아니라 TSID 라이브러리(`libs.hypersistence.tsid`)이고, 쓰는 모듈이 직접 선언합니다.
- `core` 가 쓰는 라이브러리는 `core/build.gradle.kts` 에 직접 선언합니다. 조립 모듈이 끌어오던 전이 의존에 기대면 `:core:build` 가 단독으로 안 됩니다(지금 더해 둔 것: `micrometer-core`·`jackson-annotations`·`jackson-databind`·`starter-validation`·`spring-security-oauth2-jose`·`spring-web`·`jackson-module-kotlin`·`resilience4j-spring-boot4`·`spring-boot-restclient`, 조립 모듈이 이미 같은 버전으로 쓰는 것입니다). 모듈이 갈리면 다른 모듈의 공개 프로퍼티는 스마트 캐스트가 안 되니 지역 변수로 받습니다. **`./gradlew :core:build` 가 조립 모듈 없이 통과해야 합니다.**
- 영속 클래스(`@Entity`·`@MappedSuperclass`)는 final 이 아니어야 지연 로딩 프록시가 동작합니다. 영속 클래스는 `persistence` 에만 있고, `PersistenceEntityOpenTest` 가 `@Entity`·`@MappedSuperclass`·`@Embeddable` 이 final 이 아님을 지킵니다(`core` 에 생기지 않음은 컴파일과 `BoundaryRuleTest` 몫).
- 모듈이 갈리면 Kotlin `internal` 이 모듈 경계입니다. 다른 모듈의 main 코드가 쓰는 선언은 공개로 열고, 이동 전 테스트만 쓰는 선언은 열되 plan 의 되돌릴 목록에 적습니다.

## 서비스는 유스케이스 하나

- 서비스 클래스 하나가 유스케이스 하나를 맡습니다. `@Service`로 직접 선언하고, 동사형 접두어 + `Service` 접미어로 이름 짓습니다. 예를 들어 분석 접수를 만드는 유스케이스면 `CreateAnalysisReceiptService`입니다.
- 진입 메서드는 `operator fun invoke` 하나입니다. 유스케이스가 하나뿐이라 이름을 또 지을 것이 없고, 호출부가 `createWorkspaceService(command)`로 읽힙니다.
- public 메서드가 둘이 되면 앞의 절반은 대개 조율 로직입니다. `Handler`로 내리고 컨트롤러가 직접 부르게 합니다. SSE처럼 스트림을 열기 전에 검증해야 하는 자리도 같습니다.
- 인터페이스는 구현이 둘 이상일 때 만듭니다. 유스케이스마다 `UseCase` 인터페이스를 두는 것은 보일러플레이트입니다 (YAGNI).
- **예외 — 도메인 사이 후방 의존을 끊는 포트는 구현이 하나여도 둡니다.** 낮은 층 도메인이 높은 층 도메인의 엔티티·리포지터리를 import 하는 대신, 낮은 층(`shared/application`)에 읽기 전용 인터페이스를 두고 구현은 높은 층 도메인이 가집니다. 구현이 하나뿐이라는 이유로 인터페이스를 없애면 후방 import 가 되살아납니다. 포트는 엔티티가 아니라 호출 측이 읽는 값만 담은 값 객체(`shared/domain`)를 돌려줍니다(예: `ProjectReader` → `ProjectView`). 높은 층이 구현하는 훅은 소유하는 쪽 `application` 에 둘 수도 있습니다(노트 소유 `NoteDeletionGuard`·`NoteDeletionContributor` 를 분석이 구현, 전사 소유 `TranscriptDiarizationReader` 와 워크스페이스 소유 `GuestLinkNotePort`·`GuestLinkSpeakerPort` 를 화자 분리·노트가 구현). 낮은 층이 높은 층의 서비스를 부르던 자리는 이벤트로도 뒤집습니다 — 초대 알림은 워크스페이스가 `shared/application/event` 의 `NotificationRequested`(표시용 값을 원인 쪽이 채운다)를 내고 알림의 `NotificationDispatcher` 가 동기 `@EventListener` 로 받으며(같은 트랜잭션, 던지면 초대도 롤백), 연동의 데스크톱 연결은 연동이 소유한 `DesktopConnectionPort` 를 인증이 구현합니다.

## application 은 외부 클라이언트·저장소 구현을 직접 부르지 않습니다 (APP-977)

application 이 `<도메인>.infra` 의 클래스(ai 호출·Redis 스트림·pyannote·OAuth 토큰 호출·암호화·Spring Data 저장소·advisory 잠금)를 import 하면 모듈이 갈릴 때 `core` 가 어댑터 모듈을 거꾸로 알게 됩니다. 그 자리는 **포트**로 바꿉니다.

- **포트는 그것을 쓰는 도메인의 `application` 패키지에 둡니다.** 포트 시그니처가 그 도메인의 DTO·열거형을 쓰기 때문에 `shared/application` 에 두면 `shared` 가 도메인을 거꾸로 import 합니다. `DesktopConnectionPort` 와 같은 자리입니다. 여러 도메인이 같은 포트를 쓰게 되면 그때 `shared/application` 으로 내립니다
- **이름은 `역할 + Port`** 입니다(`AgentChatAiPort`, `OAuthTokenPort`, `TokenEncryptionPort`). 같은 대상을 읽고 쓰는 쪽이 다른 클래스에 있으면 `ReadPort`·`WritePort` 로 가릅니다(`AgentChatStreamReadPort`·`AgentChatStreamWritePort`). 구현 클래스 이름은 바꾸지 않고 구현은 **기존 infra 패키지**에 둡니다 — 포트를 만드는 것이 위치 이동이 아닙니다
- 구현이 하나여도 둡니다. 도메인 사이 포트와 같은 이유입니다(없애면 import 가 되살아납니다)
- 포트 시그니처에 나오는 요청·응답 DTO(`TokenResponse`·`AgentChatMessageApiRequest`·`DiarizeApiRequest` 등)는 구현 쪽이 아니라 소유 도메인의 `application/dto` 에 둡니다. 디폴트 인자는 포트에 선언하고 구현의 `override` 는 다시 쓰지 않습니다
- Spring Data 저장소·HTTP 인터페이스 프록시(`PyannoteApi`)는 포트를 **상속**합니다. 어노테이션(`@Query`·`@PostExchange`)은 구현의 `override` 에 그대로 둡니다
- 외부 호출 경계 로그(`OutboundHttpLoggingInterceptor` 의 시작·응답 줄)와 예외·재시도·`@CircuitBreaker` 동작은 구현이 갖습니다. 포트로 옮기지 않습니다
- 전사 런타임(음성 인식·ECS 클라이언트를 쓰는 `TranscriptionStreamHandler`·`SonioxBranch`·`TranscriptionAttachment`)은 `realtime` 으로 함께 이동하므로 이 규칙 밖입니다

## 의존은 한 방향으로 흐릅니다

```
Service → Handler → Repository/Infra
```

여러 서비스가 공유하는 로직이나 컨트롤러에 직접 노출되지 않는 조율 로직은 `Handler`
(application 계층)에 둡니다. 서비스가 다른 서비스의 일을 필요로 하면 그 일을 Handler로
내려 둘이 같이 부릅니다.

**강한 규칙** — `Service → Service` 직접 호출은 두지 않습니다. 순환 참조가 생기고 결합도가
올라갑니다.

도메인 층 순서(`LAYER_ORDER`)와 한 단위로 묶는 도메인(`UNITS`)의 원본은 [`BoundaryRuleTest.kt`](../../src/test/kotlin/com/heymoa/support/BoundaryRuleTest.kt)입니다 — 여기 옮겨 적지 않습니다.

감지기는 테스트입니다. `PackageLayoutTest`가 Service → Service 주입을 소스에서 읽어 잡고,
`BoundaryRuleTest`가 **도메인 사이** import를 같은 방식으로 지킵니다 — 층 순서를 거스르는 후방
import, 도메인 순환, **영속 모듈 밖**의 허용 목록 밖 새 엔티티 선언입니다(영속 모듈에 두는 것은 막지 않습니다).
`ModuleBoundaryRuleTest`가 **같은 모듈 안 계층**을 지킵니다 — 컴파일이 모듈 사이만 막기 때문입니다. `domain`·`application`이
`presentation`을 import 하면 실패하고(허용 목록 없음), `presentation`이 `infra`를 import 하는 것은 허용 목록
(`presentation-infra-imports.txt`)에 있는 것뿐이며 그 줄은 모두 `같은-모듈-내(api|realtime)` 표시가 있어야 합니다(모듈 경계를 넘는 것은 포트나 `shared` 로 끊어 줄을 지웠고, realtime 표시는 realtime 모듈 안의 파일이어야 합니다), `core` 모듈의 `domain`·`application`이 `infra`를 import 하는 것은 허용 목록 없이 막습니다. 현재 위반은 파일·import
단위 허용 목록(`src/test/resources/boundary/`)에 있고 **줄이기만 합니다.** 위반을 해소했으면 그 줄을
지워야 테스트가 통과합니다. hook은 경로가 아니라 코드 구조라 판정이 안 되고, ArchUnit·Konsist
같은 강제 도구도 도입하지 않았습니다. 이 둘이 안 보는 것(같은 도메인 안의 계층 방향, import 없이
생기는 의존)은 여전히 리뷰의 몫입니다.

**소스를 읽는 규칙 테스트는 `RepoLayout`을 거칩니다.** 읽을 모듈 폴더는 `settings.gradle.kts`의 `include` 선언에서 얻고(조립
모듈 포함), 소스가 하나도 없으면 실패합니다. 규칙 테스트가 `src/main/kotlin`을 직접 적지 않습니다 — 모듈이 한 곳 빠져 입력이 줄어든
채 통과하는 것을 `RepoLayoutTest`가 모듈별 `git ls-files` 합과 맞대어 막습니다. 다른 모듈의 소스를 함께 읽어야 하는 규칙(`@Scheduled`
풀 이름이 빈을 가리키는지)은 모든 모듈을 한꺼번에 읽습니다.

realtime 소속은 이제 **파일 위치**(`realtime` 모듈 폴더)가 정합니다. 예전 소속 목록과 `RealtimeOwnershipRuleTest`는 철거했고(APP-1001),
조립 모듈이 `realtime` 을 `runtimeOnly` 로만 의존하므로 공용 소속 파일이 realtime 을 import 하는 것은 컴파일이 막습니다.
`ModuleBoundaryRuleTest`의 `realtime 금지 의존` 이 `realtime` 모듈 소스가 금지 패키지(분석·프로젝트·제안·화자 분리·인증·연동·에이전트)나
api 소속 파일(`presentation/api`, `common/presentation`)을 import 하지 못하게 지킵니다(허용 목록 없음). realtime 이 쓰는 공용 클래스는 `core` 로 내립니다.

노트 토픽 메시지(`NoteTopicMessage`)는 REST 응답 DTO를 필드로 쓰지 않고 자기 전용 타입을 들고 이벤트의 값에서 바로
만듭니다. 와이어 JSON은 `note-topic/messages.jsonl`로 못박혀 있어(`NoteTopicMessageWireFixtureTest`) 필드를 고치면
신구 버전이 Valkey로 주고받는 메시지가 갈라지므로 깨집니다. 이벤트 구현체가 변환부에 모두 있는지는
`NoteTopicEventCoverageTest`가 소스를 훑어 지킵니다.

## 여러 도메인이 쓰는 타입은 `shared`에 둡니다

예외·열거형·값 객체·설정 타입이 만든 도메인에 있으면 다른 도메인이 그것을 import 하느라 낮은 층이 높은
층을 거꾸로 부릅니다(`BoundaryRuleTest`). 타입을 옮겨 푸는 것이 이벤트·포트보다 먼저입니다.

**어디로 옮기나** — 위에서부터 먼저 맞는 것입니다.

1. 소유가 분명하고 그 도메인이 쓰는 쪽보다 아래 층이면 그 도메인으로 옮깁니다(`ParticipantNotInNoteException` → `note`, `InvalidDesktopAuthException` → `integration`)
2. 그렇지 않으면 `com.heymoa.shared`로 옮깁니다. 소유를 억지로 하나 고르지 않습니다

**`shared`의 구조는 도메인과 같은 층 이름을 씁니다.** 모듈 이동 단계는 패키지명을 바꾸지 않으므로 이 이름이
이후 이슈(이벤트 타입 I09, `common` 해체 I10·I20, 설정 타입 I18)의 도착지입니다.

```
com/heymoa/shared/
  domain/                  열거형 · 값 객체(포트가 돌려주는 값 포함) · 예외 기반 타입(`BaseException`) · 텍스트 정규화
  application/exception/   여러 도메인이 던지거나 잡는 예외
  application/event/       여러 도메인이 발행·구독하는 이벤트 타입과 그 기반 타입
  application/dto/         이벤트가 싣는 투영
  application/             불변식 유틸(`reject`) · 포트(`ProjectReader`·`MeetingAnalysisLifecycle`) · 여러 도메인이 쓰는 저장소 인터페이스(`AudioObjectStore`) · application 이 쓰는 도구(`afterCommit`·`DbConstraint`·`TestTraffic`)
  infra/                   `@ConfigurationProperties` 데이터 클래스(`AuthProperties` 포함) · 실행기·스케줄러 빈 이름 상수(`ExecutorNames.kt`) · 도메인 타입을 안 받는 지표(`OutboxMetrics`)
```

- `shared`는 층 순서의 맨 아래(`common` 아래)입니다. 도메인도 `common`도 import 하지 않습니다 — 옮기려는 타입이 도메인 타입을 참조하면 그 참조를 먼저 끊거나 옮기지 않습니다(`MeetingAxis`가 그래서 안 옮겨졌습니다)
- `common`은 해체 대상이라 새 공용 타입을 두지 않습니다. 남은 파일의 소속(공용·영속·api·조립)은 위치가 아니라 `src/test/resources/boundary/common-ownership.txt` 분류표가 정하고, `CommonOwnershipRuleTest`가 표에 없는 파일·`application`의 `common.infra` import·api 소속이 아닌 `common` 파일의 도메인 import를 막습니다. 전역 예외 핸들러·보안 핸들러의 도메인 import는 api 소속이라 허용됩니다
- **이벤트 타입은 발행하는 쪽이 아니라 `shared/application/event`에 둡니다.** 리스너는 반응하는 쪽에 남습니다. 이벤트가 싣는 payload(투영·값 객체·열거형)도 같이 `shared`에 둡니다 — 안 옮기면 `shared`가 `analysis`·`proposal`을 거꾸로 import 합니다. 값 객체가 엔티티를 참조하면 그 보조 함수를 값 객체에서 갈라 엔티티 쪽으로 옮깁니다(`RelationKey.open` → `RelationEvent.open`). 옮겨도 `@EventListener`·`@TransactionalEventListener`의 처리 시점은 그대로입니다(`EventListenerTimingBaselineTest`)
- **같은 이벤트·같은 종류의 리스너가 둘 이상이고 순서가 결과를 가르면 `@Order`로 고정합니다.** 실행 순서가 빈 등록 순서에 기대면 모듈 컷이 그 순서를 바꿉니다. 예: 컨텍스트 종료 때 채팅 펌프의 닫기 창 예약이 전사 드레인(최대 25초 블로킹)보다 먼저여야 합니다(`ShutdownListenerOrderTest`). `@Order` 값은 `EventTimingScanner`가 읽을 수 있게 숫자나 `Ordered.LOWEST_PRECEDENCE - n` 꼴로 씁니다. 드레인 신호(`LoadBalancerDrainingEvent`)도 이 이벤트 자리에 있고 발행은 전사 드레인 스케줄러, 구독은 노트 구독 인터셉터와 채팅 펌프가 합니다
- 옮기기 전에 문자열 속 전체 이름(JPQL·`select new`)을 `rg '"[^"]*com\.heymoa\.'`로 찾아 같이 고칩니다. 컴파일러가 못 잡고 영속 통합 테스트로만 드러납니다
- 로거를 선언한 클래스는 옮기지 않습니다(로그 `scope_name`에 의존하는 대시보드, rule [`logging`](logging.md)). **모듈 사이 이동은 패키지·클래스 이름이 같아 `scope_name` 이 안 바뀌므로 이 문장이 막는 것이 아닙니다** — 로거 이름이 바뀌는 패키지 이동에만 걸립니다. application 이 그런 `*LifecycleLog` 를 부를 때는 구현 클래스를 import 하지 않고 포트(`MeetingAnalysisLifecycle` 등, `shared/application`)를 받습니다. 구현은 제자리에 두고 포트를 구현합니다. 파라미터가 도메인 타입이면 포트는 그 도메인의 `application` 이 소유합니다(`ProjectAnalysisLifecycle`)
- **지표(`*Metrics`)는 application 이 부르면 `infra` 에 두지 않습니다.** 도메인 타입을 안 받으면 `shared/infra`, 받으면 그 도메인의 `application` 입니다(`TranscriptAnalysisMetrics` 와 같은 자리). 지표 이름·태그·등록 방식은 이동으로 바뀌지 않습니다

## 노트와 전사는 한 단위입니다

`note`와 `transcription`은 한 유스케이스 트랜잭션에서 둘을 함께 바꾸고 잠금 순서(노트 → 세션)가 도메인 계약이라 포트나 이벤트로 가르지 않습니다. **한 애그리거트가 아니라 한 트랜잭션 경계**이고, `BoundaryRuleTest`의 `UNITS`가 이 둘을 한 단위로 선언해 둘 사이 import는 도메인 후방 import로 세지 않습니다. 단위 밖으로 나가는 import는 그대로 셉니다.

함께 바꾸는 진입점(시작·종료·봉인·워치독 정산)은 `MEETING_LIFECYCLE_ENTRYPOINTS`, 잠금 순서와 잠그기 전·후 구분은 `NoteSessionLock.kt` KDoc이 정본입니다. 외부 호출(S3·소켓)은 잠금 구간 밖에서 먼저 하고, 새 진입점이 두 도메인을 함께 바꾸면 노트를 먼저 잠급니다. 회의 종료 유스케이스(`EndMeetingService`)는 로거를 선언한 클래스라 `analysis`에 둡니다.

## 삭제와 겹치는 쓰기는 한 잠금 규칙을 따릅니다

노트·프로젝트는 물리 삭제이고 딸린 행은 FK CASCADE로 사라집니다. 삭제는 **프로젝트 → 노트**를 잠근 뒤 지웁니다. 삭제와 겹칠 수 있는 쓰기(요청·스케줄러·콜백·큐 소비자)는 아래 셋을 지킵니다. 정본은 `NoteSessionLock.kt` KDoc의 「삭제와 겹치는 쓰기」이고, 경합 테스트는 `DeleteNoteConcurrencyIT`·`DeleteProjectServiceIT`·`DiarizationJobStateHandlerIT`에 모읍니다(APP-1389·1390·1393~1397).

1. **부모 행을 잠근 뒤 존재를 확인하고 씁니다.** 잠그지 않은 `findById`·`exists`는 커밋 전 삭제를 못 보고, 뒤의 INSERT가 FK 위반 500으로 끝납니다. 없으면 업무 예외(404)나 INFO로 건너뜁니다. 부모를 바꾸지 않고 자식만 넣으면 `FOR SHARE`·`FOR KEY SHARE`로 잠가 서로를 막지 않습니다.
2. **여럿을 잠그면 프로젝트 → 노트 → 자식 행(세션·잡·요청) 순서입니다.** 부분집합은 괜찮습니다. 자식 행 여럿을 부모 없이 한 트랜잭션에서 잠그면 CASCADE와 순서가 엇갈려 교착합니다 — 부모마다 트랜잭션을 나눕니다.
3. **잠금 밖에서 외부로 내보내는 일은 「의도 기록 → 부작용 → 결과 기록」으로 나눕니다.** 의도 기록은 삭제가 지우는 행을 잠근 짧은 트랜잭션입니다. 외부 호출 동안 잠금을 쥐지 않습니다.

```mermaid
sequenceDiagram
    participant W as 조립 작업자
    participant J as 잡 행 (diarization_jobs)
    participant D as 노트 삭제
    participant P as 업체 (pyannote)
    W->>J: 잠금 + ASSEMBLING → SUBMITTING (짧은 트랜잭션)
    D->>J: CASCADE 삭제 — 잠금을 기다린다
    W->>P: 제출 (잠금 밖)
    Note over D,J: 삭제가 먼저 커밋됐으면 W 는 NOTE_DELETED 를 받고 내보내지 않는다
    W->>J: provider_job_id 기록 (잡이 사라졌으면 INFO, 합본 삭제)
```

삭제가 커밋된 뒤에 새 부작용이 시작되는 일은 없습니다. 「의도 기록 뒤 삭제」는 이미 내보낸 것을 지운 것과 같게 다룹니다 — 합본은 즉시 정리가 지워 서명 URL이 404가 됩니다.

**에이전트 대화를 지우는 길은 `AgentChatDeletionHandler` 하나입니다(APP-1415).** 직접 삭제·노트 삭제·나가기·추방·탈퇴·워크스페이스 삭제가 모두 이것을 지나 하위 행(CASCADE)·도는 턴 취소 키·`CHAT_DELETED` 아웃박스·`chats.changed` 힌트를 같게 처리합니다. 무엇을 지울지는 `AgentChatDeletionTarget` 에 대상을 더하고, 낮은 층(워크스페이스·탈퇴)은 `AgentChatPurgePort` 로 부릅니다. `agent_chats` 를 원시 SQL 로 지우거나 `CHAT_DELETED` 를 따로 쓰지 않습니다.

## 회의 검토본 확정은 프로젝트 소속입니다

확정(`ApproveMeetingReviewHandler`)은 한 `REPEATABLE_READ` 트랜잭션에서 분석의 검토본을 읽고 프로젝트 지식을 쓰고 승인을 기록하고 이벤트를 발행합니다. 프로젝트 → 분석이라 허용 방향이라 포트로 가르지 않고, 단위(`UNITS`)로 묶지도 않으며, 소속은 프로젝트입니다. 반대 방향(분석 → 프로젝트)은 분석이 소유한 포트(`ProjectKnowledgeReader`·`ProjectAnalysisExpiryRecorder`)와 공용 `ProjectReader`로 풀고 구현은 프로젝트가 가집니다. 포트 구현은 호출자의 트랜잭션에 참여하므로 격리 수준과 스냅샷이 그대로입니다.

## 조회는 DAO로 가릅니다

- 목록·상세 조합·통계 요약처럼 화면 조회에 최적화된 코드는 `Dao`/`QueryDao`에 둡니다. Repository는 애그리게이트 단위 영속을 맡습니다.
- 구현은 Querydsl `JPAQueryFactory`와 `@QueryProjection` 기반 Q DTO를 씁니다. `Projections.constructor(...)`는 문자열·생성자 매칭 오류가 컴파일에 안 잡혀 쓰지 않습니다.
- 조회 DAO는 읽기만 합니다. 상태 변경·aggregate row 생성·외부 HTTP 호출은 부르는 쪽이 맡습니다.

## 엔티티는 스스로를 지킵니다

모든 애그리거트가 도메인 모델(`core`)과 JPA 엔티티(`persistence`)로 갈려 있습니다(알림 APP-949, 인증·연동 APP-959, 노트·참여자·안건 APP-978, 분석 요청·검토본 APP-983, 제안·관계 사건·분석 run APP-985, 워크스페이스·사용자 APP-997, 개인 에이전트 대화·외부 에이전트 위임 APP-999, 화자 분리·아웃박스 APP-948, 프로젝트·할 일·지식 관계·확정 기록·분석 요청·개념 요약 APP-991). 아래 네 줄은 엔티티(`persistence`) 쪽이 지키는 것이고, 모델과 엔티티를 가르는 법은 「도메인 모델과 엔티티를 가른 애그리거트」를 따릅니다.

- 생성 시 불변식 검증이나 정규화가 필요하면 주 생성자를 `private`으로 두고 의미 있는 정적 팩토리를 엽니다. Hibernate용 기본 생성자는 Hibernate 몫으로 남깁니다.
- 검증·정규화는 private 생성자의 프로퍼티 초기화 시점에 둡니다. 그래야 모든 팩토리 경로가 같은 불변식을 지납니다.
- 상태 변경은 검증·정규화를 수행하는 도메인 메서드로 합니다. 밖으로는 `protected set`까지만 엽니다 — Hibernate 프록시가 getter를 오버라이드할 수 있어야 합니다.
- 영속 프로퍼티에 `final`을 명시하지 않습니다. `allOpen`이 `@Entity` 프로퍼티를 open으로 바꿔야 하는데 `final`이 그것을 막습니다.

### 도메인 모델과 엔티티를 가른 애그리거트

`core` 의 도메인 모델은 JPA 를 모릅니다(어노테이션도 감사 기반 클래스도 없습니다). `persistence` 의 엔티티는 매핑과 영속 의미만 갖고 규칙은 도메인 모델이 갖습니다. 기준 구현은 알림(`Notification` ↔ `NotificationEntity`)이고, 조건부 갱신·펜싱이 있는 쪽의 기준은 녹음 세션(`TranscriptionSession` ↔ `TranscriptionSessionEntity`)입니다.

| 정할 것 | 규약 |
|---|---|
| 감사 기반 클래스 | 가른 엔티티는 `persistence` 의 `AuditableJpaEntity`(`com.heymoa.common.infra.persistence`)를 상속합니다. 공용 계층에는 감사 기반 클래스가 없습니다 |
| 식별자 부여 | 도메인 모델의 `id` 는 `String?` 이고 **저장 전에는 null** 입니다. 엔티티가 `@Id @Tsid val id: String? = null` 로 Hibernate 에게 맡깁니다. 도메인이 id 를 만들지 않습니다 |
| 감사 시각 | 도메인 모델의 `createdAt`·`updatedAt` 도 저장 전에는 null 입니다. 저장 뒤에는 엔티티의 감사 시각이 모델로 옮겨집니다 |
| 저장 | `Repository.save(model)` 는 **저장된 모델을 돌려줍니다**(id·감사 시각이 채워진 새 인스턴스). 넘긴 인스턴스는 바뀌지 않으니 저장 뒤에 id 가 필요하면 반환값을 씁니다. id 가 있는 모델은 저장된 행을 읽어 바뀔 수 있는 값만 반영합니다(`updatable = false` 인 열은 처음에만 씁니다) |
| 변환의 위치 | 도메인 → 엔티티는 엔티티 companion 의 `from`, 엔티티 → 도메인은 엔티티의 `toDomain()` 입니다. 둘 다 `persistence` 안에만 있습니다. 도메인은 되살리는 `restore(...)` 만 엽니다 |
| 변경 감지 | 모델은 영속 컨텍스트에 붙어 있지 않아 **변경 감지로 반영되지 않습니다.** 상태를 바꾸는 서비스는 바꾼 뒤 `save` 를 명시합니다. 비관적 락(`findByIdForUpdate`)은 그대로 걸리고 같은 트랜잭션의 `save` 가 잠긴 인스턴스를 갱신합니다 |
| 엔티티 이름 | 엔티티 클래스는 `<모델>Entity` 이고 JPA 엔티티 이름도 클래스 이름 그대로입니다(`NotificationEntity`). **`@Query` JPQL 의 엔티티 이름과 Q 클래스(`QNotificationEntity`)가 바뀌는 범위는 그 애그리거트의 `persistence` 파일뿐**이고 같은 PR 에서 고칩니다. 테이블 이름·열은 안 바뀌어 마이그레이션이 없습니다. `@Entity(name = …)` 로 옛 이름을 이어 붙이지 않습니다 |
| 조회 투영 | `@QueryProjection` 은 `persistence` 의 `<이름>Row` 가 갖고, 포트(`core`)는 어노테이션 없는 일반 `<이름>Projection` 을 돌려줍니다. Dao 구현이 `Row.toProjection()` 으로 옮깁니다. `core` 에는 `@QueryProjection` 이 남아 있지 않습니다 |

**조건부·네이티브 갱신이 있는 애그리거트**(녹음 세션부터, APP-976)는 위에 세 가지가 더 있습니다.

- **쓰기 전용 열은 모델이 읽기만 합니다.** `insertable = false, updatable = false` 인 열(캡처 원점·핸드오버)은 도메인 모델에서 `val` 이고 엔티티의 `reflect` 가 쓰지 않습니다. 쓰는 것은 영속 모듈의 조건부 UPDATE 뿐이라, 모델을 `save` 해도 그 열을 덮지 않습니다.
- **조건부 UPDATE 는 영속 모듈에 그대로 둡니다.** 임대 갱신·핸드오버 같은 조건부·네이티브 갱신은 도메인 모델을 거치지 않고 포트 메서드가 직접 합니다(`@Modifying` 의 `clearAutomatically` 여부도 그대로). 모델은 스냅샷이라 이런 갱신을 모르니, 읽는 쪽이 필요하면 따로 읽습니다.
- **같은 흐름에서 모델을 바꾸고 조건부 UPDATE 를 부르면 `save` 를 UPDATE 앞에 둡니다.** 변경 감지 시절에는 UPDATE 나 JPQL 앞의 자동 flush 가 모델의 변경을 먼저 썼는데, 명시 저장에서는 그 순서를 부르는 쪽이 지킵니다. 예외를 던져도 커밋되는 트랜잭션(`noRollbackFor`)은 던지기 전에 저장합니다.
- **부분 갱신·큰 JSON 열은 영속 모듈이 지킵니다**(발화, APP-954). `@DynamicUpdate` 와 `@JdbcTypeCode` 매핑은 엔티티에 남고, 엔티티의 `reflect` 는 바뀔 수 있는 열(화자 라벨)만 옮깁니다. 모델을 `save` 해도 본문·토큰 열은 UPDATE 에 실리지 않습니다. 모델이 여러 번 저장되며 늘어나는 객체(전사 공백)를 들고 있는 쪽은 `save` 가 돌려준 인스턴스로 갈아 끼워야 합니다 — 넘긴 인스턴스에는 id 가 없습니다.

**자식 컬렉션이 있는 애그리거트**(검토본, APP-983)는 컬렉션 매핑을 영속 모듈이 지킵니다.

- **cascade·고아 제거·정렬·조기 로딩은 엔티티에 남습니다.** 도메인 모델은 항목을 평범한 리스트로 들고 있고, 엔티티의 `reflect` 가 모델에서 빠진 항목은 컬렉션에서 빼(고아 제거), 새 항목은 끝에 더하고(cascade 삽입), 남은 항목은 값만 반영합니다. 인용·선택 같은 값 컬렉션은 같으면 건드리지 않아 행이 다시 쓰이지 않습니다.
- **값 타입도 엔티티 쪽에서 매핑합니다.** `@Embeddable` 인용·선택·원본 명제는 영속 모듈의 `…Embeddable` 이 갖고 도메인의 같은 모양 값과 `from`/`toDomain` 으로 오갑니다. 담당(`Assignee`)도 영속 모듈의 `AssigneeEmbeddable` 이 갖습니다 — 검토 항목·프로젝트 할 일·할 일 판이 같은 `assignee_*` 열로 같이 씁니다.
- **한 행을 두 곳이 쓰면 쓰는 열을 나눕니다.** 검토 항목의 노드 종료 열은 프로젝트 쪽이 `saveNode` 로, 나머지는 검토본 `save` 가 씁니다. 검토본 `save` 는 종료 열을 쓰지 않아 서로 덮지 않습니다.
- **호출자가 id 를 정하는 모델**(분석 요청)은 `save` 가 저장된 행이 있으면 읽어 반영하고 없으면 새 행으로 만듭니다. 저장 전 감사 시각은 전에 감사 기반 클래스가 그랬듯 `Instant.EPOCH` 입니다(요청의 생성 시각을 읽는 단위 시험이 저장 없이 모델을 만듭니다).

**덧붙이기만 하는 애그리거트와 임베디드 값 타입**(제안·관계 사건, APP-985)은 다음을 따릅니다.

- **한 번 넣으면 바뀌지 않는 행**(`Proposal`·`ProposalChange`·`ProposalCitation`·`RelationEvent`·`RelationEventCycle`)의 엔티티는 `from`·`toDomain()` 만 갖고 `reflect` 가 없습니다. 바뀌는 쪽은 분석 run 하나(`TranscriptAnalysisRun`: 종결·거절·발행)이고, 그 엔티티는 `reflect` 가 네 열을 옮깁니다. run 의 최초 INSERT 는 `ON CONFLICT DO NOTHING` 네이티브라 `from` 이 없고 모델의 `save` 는 이미 있는 행을 읽어 반영합니다.
- **`@Embeddable` 값 타입은 도메인에서 일반 `data class` 로 두고 영속 모듈이 `…Columns` 임베디드를 따로 둡니다**(`ProposalKey` ↔ `ProposalKeyColumns`). 같은 값이 열 이름만 달리 쓰이는 자리(관계 사건의 끝점·병합 출처)는 엔티티 쪽 `@AttributeOverrides` 가 맡고, Q 경로(`proposal.key.proposalId`)는 그대로입니다.
- **IDENTITY 식별자(`ProposalChange`·`RelationEvent`)는 저장한 뒤 돌려받은 모델에만 채워집니다.** 넘긴 인스턴스의 `id` 는 null 로 남으니 변경 id 가 필요한 흐름(제안 변경 → 판·인용의 출처)은 `saveChange` 의 반환값을 씁니다.
- **동기 리스너가 읽는 값은 이벤트 발행 앞에 저장합니다.** run 종결은 `TranscriptAnalysisRunCompletedEvent` 를 발행하기 앞서 `save` 합니다.

**개인 에이전트 대화와 외부 에이전트 위임**(agentchat·agentdelegation, APP-999)은 다음을 따릅니다.

- **턴(`AgentChatTurn`)은 읽기 전용 모델입니다.** `status`·`failureCode`·`heartbeatToken` 은 조건부 UPDATE 만 바꾸고 엔티티에 `reflect` 가 없습니다. `save` 는 새 턴을 넣을 때만 씁니다(상태는 늘 `IN_PROGRESS`). `TurnFailureCodeConverter` 는 영속 모듈의 매핑입니다.
- **한 번 넣으면 바뀌지 않는 행**(메시지·자격·사용 내역·등록 시도)의 엔티티는 `from`·`toDomain()` 만 갖습니다. 메시지의 `scope`·`refs` JSON 열(`@JdbcTypeCode`)은 엔티티에 남고 값 타입 `ScopeRef` 는 도메인에 둡니다.
- **id 를 AI 가 정하는 승인(`ToolApproval`)** 의 최초 INSERT 는 `ON CONFLICT DO NOTHING` 네이티브(`insertIfAbsent`)입니다. 모델의 `save` 는 이미 있는 행에 확정 값(`status`·`resolvedAt`)만 반영하고, `PENDING` ↔ `RESOLVING` 전이는 조건부 UPDATE 가 합니다. `decision` 은 claim 조건부 UPDATE 가 쓰고 `releaseClaim` 이 비웁니다. `requestHash` 는 `bindRequest` 조건부 UPDATE(`requestHash is null or = :hash`)가 묶습니다. 둘 다 모델에서 읽기 전용이고 엔티티 `reflect` 가 건드리지 않습니다.
- **에이전트 승인 실행 기록(`AgentApprovalExecution`)** 은 네이티브 `ON CONFLICT` INSERT 와 비어 있는 키만 채우는 조건부 JPQL UPDATE 로만 씁니다. 엔티티는 읽기 전용(`toDomain` 만)입니다.
- **바뀌는 모델은 둘뿐입니다.** 대화(제목)와 위임(사용·만료·회수). 위임을 바꾸는 길(사용 기록·본인 회수·멤버십 종료 리스너·refresh 재사용 회수)은 모두 잠그고 읽은 인스턴스를 바꾼 뒤 `save` 합니다. 대화 제목은 같은 흐름의 조건부 `touch` 앞에서 저장합니다(`touch` 의 flush 가 제목을 내보냅니다).
- **감사 시각은 저장 전 `Instant.EPOCH`** 입니다(분석 요청과 같습니다). 턴의 `createdAt`·`updatedAt` 을 읽는 워치독·정산·승인 대기 시간이 널 처리 없이 전과 같은 코드로 읽습니다.

**프로젝트·할 일·지식 관계·확정 기록·분석 요청·개념 요약**(프로젝트, APP-991)은 다음을 따릅니다.

- **프로젝트(`Project`)는 `Workspace` 와 같은 모양입니다.** `id` 는 저장 전 null, 감사 시각은 저장 전 `Instant.EPOCH` 이고, 프로젝트를 바꾸는 길(설명 수정·승인 판 올림)은 모두 바꾼 뒤 `save` 합니다. 승인 판을 올리는 세 곳(할 일 만들기·고치기, 회의 확정, 확정 뒤 관계 반영)은 프로젝트 잠금을 쥔 채 올리고 곧바로 저장합니다.
- **지식 노드는 모델이 아닙니다.** 노드는 확정된 검토 항목이라 검토본 엔티티가 갖고, 프로젝트 쪽은 `saveNode` 로 종료 열만 씁니다. 할 일·할 일 판·관계·확정 기록은 프로젝트 모델이 갖는 다른 표라 노드 저장과 겹치는 열이 없습니다.
- **바뀌는 모델과 바뀌는 열.** 할 일(`revise`: 판·값), 관계(`end`: 닫힌 시각 하나), 분석 요청(실행 정보·콜백·지각 콜백), 개념 요약(상태·성공 기록). 할 일 판·확정 기록은 한 번 넣으면 바뀌지 않아 엔티티에 `reflect` 가 없습니다. 분석 요청의 만료 시각은 스윕의 조건부 UPDATE 만 쓰고 `reflect` 는 건드리지 않습니다.
- **값 컬렉션을 모델이 들면 엔티티가 EAGER 로 읽습니다.** 관계의 근거 발화(`evidence`)는 모델이 들고 있어 트랜잭션 밖에서도 모델로 옮길 수 있도록 `EAGER` + `SUBSELECT` 입니다.
- **도메인 값이 이미 있으면 모델을 또 만들지 않습니다.** 요약 진술·소스는 `ProjectSummaryContent.Statement`·`Source` 값이 이미 있어 도메인 모델이 없고, 포트(`saveAll(requestId, statements)`)가 값을 받아 엔티티(`ProjectSummaryStatementEntity`·소스·근거)가 cascade 로 넣습니다. 소스의 `KnowledgeReference` 는 영속 모듈의 `KnowledgeReferenceEmbeddable` 이 열(`item_id`·`item_revision`)을 덮어씁니다.

**지연 로딩 값 컬렉션과 큐 행이 있는 애그리거트**(화자 분리 잡·아웃박스, APP-948)는 다음을 따릅니다.

- **모델이 읽는 순간에야 싣는 컬렉션은 `Lazy` 로 받습니다.** 화자 분리 잡의 처리 대상 줄(`mappings`)은 수천 줄이라 잡을 읽을 때 싣지 않습니다(APP-744). `DiarizationJob.restore` 가 컬렉션을 읽는 함수를 받아 처음 `mappingResult` 를 읽을 때 평가하고, 트랜잭션 안에서만 읽습니다. 엔티티의 `reflect` 는 `mappedAt` 이 바뀔 때만 컬렉션을 만집니다 — 안 바뀐 저장이 컬렉션을 읽거나 다시 쓰지 않습니다.
- **집어서 바로 쓰는 갱신은 영속 모듈이 모델을 거쳐 반영합니다.** 화자 분리 잡의 `claimNext`(SKIP LOCKED)는 id 를 집은 뒤 엔티티를 모델로 옮겨 `startAssembling` 을 부르고 곧바로 `reflect` 합니다. 조건부 UPDATE(`recordMerged`·`recordSubmitted`)는 영속 모듈에 그대로 있습니다.
- **일련 식별자(IDENTITY) 행의 `save` 는 새 행에만 알립니다.** 아웃박스 `save` 는 id 가 없으면 저장하고 `OutboxEventSaved` 를 발행하며, id 가 있으면(집은 행의 발행·실패 표시) 알리지 않습니다. 집은 행을 바꾸는 `PublishOutboxHandler` 는 모든 경로(발행·실패·미룸)에서 바꾼 뒤 `save` 합니다.

**명시 저장에서 지켜야 하는 것 넷**(노트부터, APP-978)입니다.

- **응답이 감사 시각을 싣고 이어지는 조회와 같아야 하면 `saveAndRefresh` 를 씁니다.** 변경 감지 시절에는 `flush()` 뒤 `refresh(entity)` 로 `updatedAt` 을 DB 정밀도(마이크로초)로 되읽었는데, 모델은 엔티티를 안 쥐고 있어 그 둘을 포트에 둘 수 없습니다. `NoteRepository.saveAndRefresh` 가 저장하고 flush 하고 되읽은 모델을 돌려주고, 부르는 쪽은 그 반환값을 응답에 씁니다(회의 종료). 대부분의 `save` 는 되읽지 않습니다.
- **동기 이벤트 리스너가 읽는 값은 이벤트를 발행하기 전에 저장합니다.** 같은 트랜잭션에서 리스너가 `findById` 로 읽는 엔티티는 모델의 변경을 `save` 때 받습니다. 발행 뒤에 저장하면 리스너가 옛 값을 봅니다(봉인·오디오 표시·종료).
- **예외를 던져도 커밋되는 상태 전이는 던지기 전에 저장합니다.** 만료된 초대는 EXPIRED 로 바뀐 채 예외를 던지고 `noRollbackFor` 가 그 전이를 커밋하는데, 모델은 변경 감지가 없어 던지기 전에 `save` 하지 않으면 전이가 사라집니다(`InvitationPendingHandler`). 초대 `save` 는 그 자리에서 flush 합니다 — 부분 유니크 위반이 호출자의 `catch` 안에서 올라와야 하고, 옛 PENDING 의 EXPIRED 전이가 새 PENDING 의 INSERT 보다 먼저 나가야 합니다.
- **같은 행의 모델을 한 트랜잭션에서 둘 들고 둘 다 저장하지 않습니다.** 모델은 스냅샷이라 나중 `save` 가 앞의 변경을 옛 값으로 되돌립니다. 잠근 한 인스턴스를 바꾸고 그것을 저장합니다.

한 모듈 안에서 KSP 가 만든 Q 타입은 그 모듈의 소스와 그 모듈에 의존하는 모듈이 씁니다. 엔티티는 모두 `persistence` 에 있어 Q 타입은 `persistence` 의 Dao 가 자기 모듈의 Q 타입만 씁니다. `core` 에는 KSP·Querydsl 설정이 없습니다.

## 대기·간격·시한은 Properties 로 받는다

- 기다리는 시간(`await` 의 timeout, `sleep`·폴링 간격, 유예, 드레인 한도)은 코드에 박지 않고 `Properties` 로 받습니다. application 이 읽는 `Properties` 는 도메인 `infra` 가 아니라 `shared/infra` 에 선언합니다(application 이 `<도메인>.infra` 를 import 하지 않게). 빈 이름 상수(`@Async`·`@Qualifier` 에 쓰는 것)도 같은 곳입니다. 설정을 선언한 `@Configuration` 클래스는 도메인 `infra` 에 남습니다. 하드코딩한 값은 테스트에서 줄일 수 없어, 그 대기가 케이스마다 실제 시간으로 쌓입니다.
- 줄일 때는 값끼리의 **비율**을 지킵니다. 테스트가 시한을 일부러 합보다 길게 잡는 경우(예: 드레인 한도)가 있고, 비율이 깨지면 검증이 약해집니다.
- 기다림 자체를 `Waiter`·`Sleeper` 로 감싸 가상 시간으로 돌리지 않습니다. 실제 스레드와 `CountDownLatch` 가 섞이면 가짜 대기가 「시간이 다 됐다」와 「상대가 곧 끝낸다」를 가르지 못해 결정적이지 않고, 비동기 경로가 늘 때마다 주입을 지켜야 하는 부담만 남습니다. `Clock` 은 벽시계(저장 시각·경과 계산)에만 씁니다.
- 예외는 테스트 스레드가 기다리지 않는 fire-and-forget 닫기, 조건이 만족되면 바로 빠지는 짧은 폴링 상수입니다.
- 근거와 실측은 docs repo `projects/_미분류/APP-809/spec.md` 에 있습니다.
