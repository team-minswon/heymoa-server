# 테스트 스택과 명명

## 무엇으로 쓰나

| 종류 | 도구 | 기반 클래스 | 접미어 |
|---|---|---|---|
| 단위 | Kotest `DescribeSpec` + MockK | — | **`Test`** |
| 단위 (Spring 설정·계약) | JUnit 5 | — | **`Test`** |
| 통합 | JUnit 5 | `AbstractIntegrationTest` | **`IT`** |
| 통합 (소켓만, DB 불필요) | JUnit 5 | — | **`IT`** |
| API | JUnit 5 | `AbstractApiTest` | **`ApiTest`** |
| **인수** | JUnit 5 | `AbstractAcceptanceTest` | **`AcceptanceTest`** |

- 통합 테스트는 대상 클래스명 + **`IT`** (`OAuth2LoginService` → `OAuth2LoginServiceIT`).
- API는 대상 클래스명 + **`ApiTest`** (`WorkspaceController` → `WorkspaceControllerApiTest`).
- 인수 테스트는 **흐름 이름** + `AcceptanceTest` (`WorkspaceInvitationAcceptanceTest`). 대상이 클래스가 아니라 시나리오라 컨트롤러명을 붙이지 않습니다.
- **`*IntegrationTest` 접미어나 대상 클래스명을 뺀 축약형을 쓰지 않습니다.** `*Spec`도 쓰지 않습니다.

## API와 인수 테스트를 가르는 기준

셋이 목적으로 갈립니다. 같은 API를 세 곳에서 보게 되면 층을 잘못 고른 것입니다.

| 층 | 무엇을 | 예 |
|---|---|---|
| **Docs** | **문서(OpenAPI 스니펫)를 만든다.** `@WebMvcTest`로 컨트롤러 하나만 올리고 서비스는 목 | 검증 400, 인가 403, 핵심 업무 예외 |
| **API** | **API 하나**를 진입부터 DB까지 | `잘못된 길이의 워크스페이스 ID를 거부한다` |
| **인수** | **여러 API를 엮은 흐름** | `초대를 수락하면 멤버가 되고 대기 중 초대에서 사라진다` |

**`ApiTest`에 여러 API를 엮지 마세요.** 실측(APP-357) 결과 56개 중 54개가 실질적으로 엔드포인트
하나만 보고 있었고, 파일명도 `{Controller}ApiTest`라 컨트롤러를 가리킵니다. 흐름은 인수 테스트 자리입니다.

반대로 **인수 테스트에 단일 엔드포인트 검증을 넣지 마세요.** 그건 이미 `DocsTest`나 `ApiTest`가 봅니다.

**기준은 호출 횟수가 아닙니다** — 같은 엔드포인트를 값만 바꿔 여러 번 부르는 검증 케이스나, 검증
대상을 만들기 위한 최소 준비는 `ApiTest`에 그대로 둡니다. **테스트의 주제가 API 사이의 연결인가**를
봅니다.

### 인수 테스트는 한글로 부릅니다

각 단계를 `support/acceptance/`의 `*Steps` 컴포넌트에 한글 메서드로 두고, 흐름은 그 호출을
나열해 문장으로 읽히게 씁니다.

```kotlin
val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "invitee@example.com", MEMBER)
알림.읽음으로_표시한다(피초대자, 알림ID)
워크스페이스.초대를_수락한다(피초대자, 초대ID)
```

**준비와 실행을 이름으로 가릅니다** — `~를 만든다`는 DB 직접 저장(전제)이고 `~한다`는 HTTP
호출(검증 대상)입니다.

ktlint의 `function-naming`·`property-naming`(과 `support/acceptance/`에서는 `class-naming`)은
`.editorconfig`에서 **인수 테스트 두 디렉터리에만** 꺼져 있습니다. 그 밖에서는 살아 있으니 한글
식별자를 다른 곳에 쓰지 마세요.

### 프로토콜 배관은 `support/stomp/`에

전사 흐름은 REST와 STOMP를 번갈아 탑니다. STOMP 클라이언트(`TranscriptionSocketClient` ·
`TranscriptionSocket`)는 `support/stomp/`에 한 벌만 두고 `ApiTest`와 인수 테스트가 같이 씁니다.
**테스트 파일 안에 소켓 배관을 다시 만들지 마세요** — 원래 `TranscriptionStompControllerApiTest`가
private으로 들고 있었고, 그대로 뒀으면 인수 테스트가 같은 80줄을 복사해야 했습니다. 가장 예민한
인프라가 두 벌이 되면 한쪽만 고쳐집니다.

포트는 `Environment`에서 **호출 시점에** 읽습니다. `@Value`로 주입하면 안 됩니다 —
`local.server.port`는 웹 서버가 뜬 뒤에 환경에 들어가는데 빈 생성은 그보다 먼저입니다.

### 기반 클래스를 새로 만들지 마세요

`AbstractAcceptanceTest`는 `AbstractApiTest`를 **상속**합니다. 애노테이션을 새로 달면 Spring
컨텍스트 캐시 키가 갈라져 **컨텍스트가 한 벌 더 뜹니다.** 같은 이유로 `@DynamicPropertySource`도
쓰지 않습니다 — 아래 "컨텍스트를 늘리지 않기" 참조.

## 컨텍스트를 늘리지 않기

`@SpringBootTest` 컨텍스트 하나는 JPA·Flyway·Security·WebSocket을 전부 올리는 완전한 기동입니다.
캐시 키가 갈라질 때마다 그만큼 다시 뜹니다.

**키를 가르는 것들** — `@DynamicPropertySource`, `@MockkBean`, `@SpykBean`, `@ActiveProfiles`,
`@TestPropertySource`, `webEnvironment` 차이.

APP-357 전에는 이것 때문에 컨텍스트가 13개였고, 그중 8개가 `@DynamicPropertySource`였습니다.

**외부 HTTP mock 주소는 `@DynamicPropertySource`로 꽂지 마세요.** `support/mockserver/`의 공유
`MockServers`(`ai`·`oauth` 두 대)를 쓰면 `AbstractIntegrationTest`의 initializer가 프로퍼티를
넣어주므로 컨텍스트가 안 갈라집니다. 상태는 `MockServerResetExtension`이 매 테스트 전에 비웁니다.

`@MockkBean`·`@SpykBean`은 정말 필요할 때만 씁니다 — 하나가 컨텍스트 하나입니다.

## 엔티티 저장은 공용 fixture로

`support/fixture/Fixtures.kt`(`@Component`)에 조각과 조합이 있습니다. 생성자에
`private val fixtures: Fixtures`를 추가하면 주입됩니다.

| | 무엇 |
|---|---|
| 조각 | `workspace()` `user(workspace)` `member(workspace, user, role)` `project(workspace)` `note(project)` `addMember(workspace)` |
| 조합 | `memberWithNote()` — 5단 체인 · `noteOnly()` — 멤버 없는 3단 체인 |

**조합이 안 맞으면 조각을 조립하세요.** 테스트가 워크스페이스나 프로젝트를 이름으로 잡아야
하거나, 노트를 여러 개 만들거나, **멤버십을 일부러 만들지 않아야** 할 때가 있습니다
(`RecoverTranscriptionSessionsHandlerIT`는 검증 대상이 멤버십을 안 봅니다). 조각이 있는 이유가
그것입니다.

**테스트 파일 안에 `saveXxx` 헬퍼를 새로 만들지 마세요.** 예전에 5단 체인이 8곳, 3단 체인이
19곳에 이름만 다르게 복붙되어 있었습니다.

값을 단언하는 자리는 예외입니다 — 이메일로 유저를 조회하는 서비스처럼 **fixture의 기본값(UUID)이
테스트를 깨뜨리는 곳**은 값을 명시합니다.

**단위는 Kotest가 기본이지만 절대 규칙이 아닙니다.** Spring 슬라이스나 설정 검증처럼 JUnit이
자연스러운 자리는 JUnit을 씁니다. 억지로 변환하지 마세요.

**실제 외부 서비스를 부르는 테스트를 두지 않습니다.** 태그로 격리한 opt-in 스모크 테스트도
마찬가지입니다 — 평소에 안 도니 썩고, 태그 필터를 누가 건드리면 env가 없어 **스킵이 아니라
실패**하며, 돌면 실제 API 비용이 나갑니다. 실제로 `ElevenLabsRealtimeTranscriptionSmokeTest`가
그래서 지워졌습니다(APP-357). 외부 연동은 `MockWebServer`로 검증합니다.

**`IT`는 "느린 것"이지 "`AbstractIntegrationTest`를 상속한 것"이 아닙니다.** 실제 소켓만 쓰고
DB가 필요 없으면 기반 클래스 없이 `IT`입니다 (`HeymoaAiApiIT`). PostgreSQL을 억지로 붙이지
않습니다.

## 외부 HTTP는 MockWebServer만

외부 API 상대를 목킹할 때 **`MockWebServer`를 씁니다. `MockRestServiceServer`를 쓰지 않습니다.**

`MockRestServiceServer`는 `ClientHttpRequestFactory`를 목으로 갈아끼웁니다 — 소켓을 안 타므로
HTTP 버전 협상·커넥션·실제 직렬화를 **원리적으로** 못 봅니다.

APP-217이 그래서 프로덕션까지 갔습니다. JDK HttpClient가 평문 대상에 h2c 업그레이드를 시도하며
첫 요청을 본문 없이 보냈고, **분석 디스패치가 10시간 동안 100% 실패하는 내내 테스트는
초록**이었습니다. 더구나 그 수정(HTTP/1.1 고정)이 바로 목으로 대체되는 factory 안에 있어서,
`MockRestServiceServer`로는 수정이 도는지 확인할 방법조차 없습니다.

"순수 로직만 예외" 같은 카브아웃을 두지 않습니다 — 판단이 가장 어려운 순간에 판단을 요구합니다.

응답만 `enqueue`하고 넘어가지 마세요. **`takeRequest()`로 실제 도착한 요청을 단언**해야
본문 유실이 잡힙니다.

## 무엇이 보이고 무엇이 안 보이나

**CI는 2026-08-01부터 잠정 중단입니다** (Actions 비용). 자동으로 도는 것이 없으니 아래 셋은
로컬 `./gradlew spotlessCheck build`가 유일한 감지기입니다.

spotless target은 `src/**/*.kt`와 `*.gradle.kts`뿐입니다. 아래는 **어떤 도구도 안 봅니다.**

- `deploy/` 아래 전부 (`compose.yml`·`deploy.sh`·`Dockerfile`)
- `src/main/resources/application-prod.yml`
- `logback-spring.xml`

테스트도 전부 `@ActiveProfiles("test")`라 prod 프로파일은 한 번도 로드되지 않습니다.
**`./gradlew spotlessCheck build` 초록불이 "검증 끝"이 아닙니다.**

이 파일들에 **"일반적으로 좋은 값"을 추정으로 넣지 않습니다.** 넣었으면 배포 후 무엇을 보고
확인할지를 PR의 Impact에 적습니다. APP-254가 그렇게 나갔고, 메트릭이 전량 유실됐는데 트레이스는
멀쩡해서 원인을 찾는 데 오래 걸렸습니다.
- JUnit 통합 테스트의 값·예외 검증은 AssertJ `assertThat` / `assertThatThrownBy`입니다.
- **`@DisplayName`을 쓰지 않습니다.** Kotlin backtick 한글 메서드명으로 의도를 씁니다. 모든 테스트 이름(Kotest 스펙 명칭 포함)은 한글입니다.

## 무엇을 테스트하나

Getter/Setter나 보일러플레이트에 대한 의미 없는 테스트는 쓰지 않습니다 (YAGNI).
아래 셋에 집중합니다.

| 영역 | 무엇을 |
|---|---|
| 동시성 | 비관적 락 획득, 데이터 누수 방지 |
| 분기 흐름 | 멱등성·레이트 리밋의 엣지 케이스 |
| 핵심 흐름 | API 진입부터 백그라운드 Worker 접수까지를 잇는 인수 테스트 |

### 소스를 거울처럼 되읽는 테스트를 두지 않습니다

**실패할 수 없는 테스트는 통과해도 아무것도 보증하지 않습니다.** 판정 기준은 "이 테스트가 빨개지려면
무엇이 잘못돼야 하나"이고, 답이 "선언을 고치면"이면 거울입니다.

APP-357이 이 기준으로 둘을 지웠습니다.

- `InitialSchemaIT` — Flyway가 만든 테이블·인덱스가 마이그레이션 파일에 적힌 그대로인지 봤습니다.
  마이그레이션을 고치면 테스트도 같이 고치게 되니 회귀를 못 잡고, `doesNotContain("folders")`는
  이미 어디에도 없는 테이블을 지키고 있었습니다. 이름은 "실제 조회 정렬과 일치"라고 했지만
  **쿼리는 한 줄도 안 봤습니다.**
- `MeetingLifecycleBackfillIT` — `V17`의 `UPDATE`를 테스트가 직접 다시 실행했습니다. 일회성
  백필은 이미 프로덕션에서 돌았고 Flyway 체크섬이 동결합니다. 같은 이유로 `V16` 쪽
  (`MeetingPausedBackfillIT`)을 먼저 지웠는데 이것만 남아 있었습니다.

**설정 테스트는 거울이 아닙니다.** `TranscriptionStompConfigTest`는 남깁니다 — heartbeat scheduler가
Spring 기본 `taskScheduler`를 덮으면 `@Scheduled` 작업과 풀을 공유하게 되고, 큐 포화 시
`CallerRunsPolicy`로 backpressure를 거는 것은 프로퍼티에서 안 보이는 설계 결정입니다.
**선언이 아니라 그 선언이 만드는 위험을 지키는지**가 갈림길입니다.

## 커버리지는 숫자가 아니라 자리를 봅니다

**하한을 두지 않습니다**(APP-308). 숫자로 막으면 단언 없는 테스트로 숫자를 올리게 됩니다.
강제하지 않은 채로 LINE 96%가 나오는 것이 그 결정이 옳았다는 증거입니다.

```bash
./gradlew koverXmlReport     # build/reports/kover/report.xml
```

리포트를 볼 때 **퍼센트가 아니라 무엇이 안 덮였는지**를 봅니다. 남은 구멍은 대부분 catch 블록·
재시도 루프·거절 경로이고, 그중 **그 클래스가 존재하는 이유인 분기**가 안 덮인 것만 채웁니다.

Querydsl KSP 생성물은 `annotatedBy("com.querydsl.core.annotations.Generated")`로 제외합니다.
**`Q*` 글롭을 쓰지 마세요** — 손으로 쓴 `QuerydslConfig`가 같이 걸립니다.

아래는 커버리지가 낮아도 그대로 둡니다. 숫자를 올리려고 손대면 위 원칙을 어기는 것입니다.

- `@Scheduled` → 서비스 1줄 위임 어댑터 (위임 대상이 덮여 있으면 충분)
- 응답 DTO·Companion 팩토리 (계약은 DocsTest·`ExposedEnumContractTest`가 잡습니다)
- Properties/Config (값 바인딩이라 단언할 로직이 없습니다)
- 단순 위임 Repository 구현

## 커밋 전

```bash
./gradlew spotlessCheck build
```

ktlint가 `build`를 게이트합니다. **CI가 멈춰 있어 이것을 안 돌리면 아무도 안 잡아줍니다** —
PR에 빨간불조차 안 뜹니다.
