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
| 슬라이스 (`AbstractWebTest`, `api` 모듈) | JUnit 5 | `AbstractWebTest` | 문서 스니펫을 만들면 **`DocsTest`**, 그 밖의 MVC 배선(예외 핸들러·필터)은 **`IT`** |

- 테스트 이름은 `~한다` 체로 씁니다.
- 통합 테스트는 대상 클래스명 + **`IT`**입니다. 예를 들어 `SendInviteService`의 통합 테스트는 `SendInviteServiceIT`입니다.
- API는 대상 클래스명 + **`ApiTest`**입니다. 예를 들어 `ArticleController`면 `ArticleControllerApiTest`입니다.
- 인수 테스트는 **흐름 이름** + `AcceptanceTest`입니다. 예를 들어 주문 취소 흐름이면 `OrderCancelAcceptanceTest`입니다. 대상이 클래스가 아니라 시나리오라 컨트롤러명을 붙이지 않습니다.
- `*IntegrationTest` 접미어나 대상 클래스명을 뺀 축약형을 쓰지 않습니다. `*Spec`도 쓰지 않습니다.

## API와 인수 테스트를 가르는 기준

셋이 목적으로 갈립니다. 같은 API를 세 곳에서 보게 되면 층을 잘못 고른 것입니다.

| 층 | 무엇을 | 예 |
|---|---|---|
| **Docs** | **문서(OpenAPI 스니펫)를 만든다.** `AbstractWebTest`의 공유 `@WebMvcTest` 슬라이스에서 서비스는 목 | 검증 400, 인가 403, 핵심 업무 예외 |
| **API** | **API 하나**를 진입부터 DB까지 | `잘못된 길이의 워크스페이스 ID를 거부한다` |
| **인수** | **여러 API를 엮은 흐름** | `초대를 수락하면 멤버가 되고 대기 중 초대에서 사라진다` |

**`ApiTest`에 여러 API를 엮지 마세요.** 파일명이 `{Controller}ApiTest`라 컨트롤러 하나를
가리킵니다. 흐름은 인수 테스트 자리입니다. 반대로 인수 테스트에 단일 엔드포인트 검증을 넣지
마세요. 그건 이미 `DocsTest`나 `ApiTest`가 봅니다.

기준은 호출 횟수가 아닙니다. 같은 엔드포인트를 값만 바꿔 여러 번 부르는 검증 케이스나, 검증
대상을 만들기 위한 최소 준비는 `ApiTest`에 그대로 둡니다. 테스트의 주제가 API 사이의
연결인가를 봅니다.

### 인수 테스트는 한글로 부릅니다

각 단계를 `support/acceptance/`의 `*Steps` 컴포넌트에 한글 메서드로 두고, 흐름은 그 호출을
나열해 문장으로 읽히게 씁니다.

```kotlin
val 초대ID = 워크스페이스.초대한다(관리자, 제품팀, "invitee@example.com", MEMBER)
알림.읽음으로_표시한다(피초대자, 알림ID)
워크스페이스.초대를_수락한다(피초대자, 초대ID)
```

준비와 실행을 이름으로 가릅니다. `~를 만든다`는 DB 직접 저장이라 전제이고, `~한다`는 HTTP
호출이라 검증 대상입니다.

ktlint의 `function-naming`·`property-naming`(과 `support/acceptance/`에서는 `class-naming`)은
`.editorconfig`에서 인수 테스트 두 디렉터리에만 꺼져 있습니다. 그 밖에서는 살아 있으니 한글
식별자를 다른 곳에 쓰지 마세요.

### 프로토콜 배관은 realtime 의 `support/stomp/`에

전사 흐름은 REST와 STOMP를 번갈아 탑니다. STOMP 클라이언트(`TranscriptionSocketClient` ·
`TranscriptionSocket`)는 `realtime/src/testFixtures/…/support/stomp/`에 한 벌만 두고 `ApiTest`와 인수 테스트가 같이 씁니다.
**테스트 파일 안에 소켓 배관을 다시 만들지 마세요.** 연결·구독·타임아웃을 다루는 80줄짜리
비동기 코드가 두 벌이 되면 한쪽만 고쳐지고, 그 어긋남은 재현이 안 되는 실패로 나옵니다.

포트는 `Environment`에서 호출 시점에 읽습니다. `@Value`로 주입하면 안 됩니다.
`local.server.port`는 웹 서버가 뜬 뒤에 환경에 들어가는데 빈 생성은 그보다 먼저입니다.

### 단위 테스트는 대상 소스가 있는 모듈에 둡니다

**Spring 컨텍스트를 쓰지 않는 단위 테스트**(Kotest `DescribeSpec`+MockK, 도메인·서비스·핸들러)는 대상 클래스가 있는 모듈의
`src/test/kotlin/`에 같은 패키지 경로로 둡니다. `core`의 테스트 의존(JUnit·Kotest·MockK)은 `core/build.gradle.kts`가 선언합니다. 모듈마다
테스트 JVM이 따로 뜨지만 Spring 컨텍스트는 뜨지 않습니다.

조립 모듈(루트) `src/test/`에 남는 것은 아래입니다.

- `AbstractIntegrationTest`·`AbstractApiTest`·`AbstractAcceptanceTest`를 쓰는 통합·API·인수. (`AbstractWebTest` 슬라이스와 `*DocsTest`는 `api` 모듈 소속입니다.) **영속 계층 통합 테스트(`infra/persistence` 아래 전부)도 여기입니다** — 영속 모듈은 api·realtime을 못 보고, 영속 전용 컨텍스트를 두면 컨텍스트가 늘어납니다
- 여러 모듈의 소스·설정·계약 파일을 읽는 테스트(`PackageLayoutTest`·`ApplicationYamlTest`·`BaseExceptionMappingTest`·경계 규칙 테스트). 계약을 만들거나 읽는 테스트(`*DocsTest`·`AsyncApi*`)는 이미 `api`·`realtime` 으로 옮겨져 있습니다
- 루트의 테스트 지원 코드(`com.heymoa.support.*`)나 다른 모듈의 구현(`persistence`·`infra`)을 함께 써야 하는 옛 단위 테스트 — 대상 모듈에서는 그 클래스가 안 보입니다. 그 밖의 단위 테스트는 대상 모듈의 `src/test/`에 둡니다
- 클래스패스 전체를 전제하는 테스트(`OutboundHttpClientFactoryTest`는 Apache 클라이언트가 실행 클래스패스에 있어야 의미가 있습니다)

### 지원 코드는 모듈별 testFixtures에 둡니다

여러 모듈의 테스트가 함께 쓰는 지원 코드는 그 코드가 의존하는 가장 아래 모듈의 `src/testFixtures/`(Gradle
`java-test-fixtures`)에 두고, 패키지 이름은 그대로(`com.heymoa.support.…`) 유지합니다.

| 모듈 | testFixtures |
|---|---|
| `core` | 문서 응답 상수 `support/docs/DocsFixtures`, 둘 이상 모듈이 읽는 테스트 리소스(`openapi/`·`contracts/`·`fixtures/`), 저장소 파일 위치 `support/RepoLayout`, 관측 캡처 `support/metrics`·`support/log`, 테스트 프로필 설정 `application-test.yml`, 분석 응답 빌더 `support/fixture/MeetingAnalysisResponses`·`TestTsid` |
| `api` | 서버 전체 컨텍스트와 슬라이스가 함께 스캔하는 검사 전용 엔드포인트 `support/LargeJsonController`(`AppResponse` 를 쓰므로 api 소속) |
| `persistence` | 엔티티 저장 `support/fixture/Fixtures`(`*JpaRepository`를 직접 씁니다), 컨테이너 초기화·데이터 정리 `support/postgres`·`support/valkey` |
| `realtime` | 전사 STOMP 클라이언트 `support/stomp`, Soniox 목 `support/soniox` |

### realtime 시험은 realtime 모듈에 둡니다

realtime 소스(전사 스트림 런타임·STOMP·노트 토픽)를 대상으로 하고 Spring 전체 컨텍스트를 쓰지 않는 단위 시험과
WebSocket 계약 시험(`AsyncApi*`·`*WebSocketDocsTest`)은 `realtime/src/test/`에 둡니다. `:realtime:test` 로 돌고, 이 모듈 시험은
api 모듈 클래스를 import 하지 못합니다(컴파일이 막습니다). `asyncapi.yml` 은 `realtime/build.gradle.kts` 가 test 태스크의 입력으로 선언합니다.

**realtime 모듈만 올린 Spring 컨텍스트 시험은 만들지 않습니다.** 포트 구현이 `persistence`·`infra` 에 있어 기동하지 않습니다.
서버 전체 컨텍스트를 쓰는 시험(`AbstractIntegrationTest`·`AbstractApiTest` 상속, 인수 시험, STOMP 핸드셰이크 인증)은 realtime 소스를 대상으로 해도
조립 모듈 테스트에 남습니다. 모듈 클래스의 `internal` 선언은 그 모듈 테스트에서만 쓰는 것이면 `internal` 로 둡니다.

**서버 전체 컨텍스트 기반 클래스**(`AbstractIntegrationTest`·`AbstractApiTest`·`AbstractAcceptanceTest`)와
그 `@Import`·초기화 순서·확장 목록은 조립 모듈 테스트(`src/test/`)에 둡니다. 모듈 클래스를 import 하는 드레인 확장도
거기 있습니다. testFixtures는 한 모듈보다 위의 클래스를 import 하지 못하므로, 모듈 클래스를 import 해야 하면 조립 모듈 테스트에 둡니다.

컨테이너는 JVM 안에서 한 번 뜨는 동반 객체 구조(`PostgresContainerInitializer`·`ValkeyContainerInitializer`)를 지킵니다.
테스트 JVM 하나에 PostgreSQL·Valkey가 한 대씩만 뜹니다.

### 기반 클래스를 새로 만들지 마세요

`AbstractAcceptanceTest`는 `AbstractApiTest`를, `AbstractApiTest`는 `AbstractIntegrationTest`를
상속합니다. 셋이 `@SpringBootTest` 컨텍스트 **한 벌**을 나눕니다(그래서 `IT`도 포트를 엽니다). 애노테이션을 새로 달면 Spring
컨텍스트 캐시 키가 갈라져 컨텍스트가 한 벌 더 뜹니다. 같은 이유로 `@DynamicPropertySource`도
쓰지 않습니다. 아래 "컨텍스트를 늘리지 않기"를 보세요.

## 컨텍스트를 늘리지 않기

`@SpringBootTest` 컨텍스트 하나는 JPA·Flyway·Security·WebSocket을 전부 올리는 완전한 기동입니다.
캐시 키가 갈라질 때마다 그만큼 다시 뜹니다.

키를 가르는 것은 `@DynamicPropertySource`, `@MockkBean`, `@SpykBean`, `@ActiveProfiles`,
`@TestPropertySource`, 그리고 `webEnvironment` 차이입니다.

**Docs·Web 검사(`@WebMvcTest`)도 한 벌을 나눕니다.** `api` 모듈 테스트에 있고(`api/src/test/…/support/docs/`) Boot 설정은 같은 모듈의 `ApiSliceApplication` 입니다 — 조립 모듈의 `Application` 은 api 에서 안 보입니다. api 테스트는 `realtime`·`infra`·`persistence` 클래스를 import 하지 않으므로, 목·제외 항목은 api 가 보는 타입(공용 포트·core 서비스)으로만 적습니다. 슬라이스는 조립 모듈의 `application.yml`·`ValidationMessages.properties` 를 빌드가 복사해 읽습니다. 목은 `AbstractWebTest` 한 곳에
`@MockkBean(types = [...])`로 모여 있고 검사는 `@Autowired`로 받습니다. 검사 파일에
`@WebMvcTest(X::class)`·`@MockkBean`·`@Import`를 달면 그 파일 하나가 슬라이스를 한 벌 더
띄웁니다. 컨트롤러를 새로 만들면 그 의존을 `AbstractWebTest`에 더합니다.

컨텍스트가 몇 벌 뜨는지는 `build/test-results/test/*.xml`(모듈이면 `<모듈>/build/test-results/test/*.xml`)의 `Started … in … seconds` 줄로 셉니다
(`HikariPool-N`은 DB 없는 슬라이스를 못 셉니다). 지금 몇 개인지를 여기 적지
않습니다. 세는 법만 알면 되고, 숫자는 적는 순간 낡습니다.

**외부 HTTP mock 주소는 `@DynamicPropertySource`로 꽂지 마세요.** `support/mockserver/`의 공유
`MockServers`(`ai`·`oauth` 두 대)를 쓰면 `AbstractIntegrationTest`의 initializer가 프로퍼티를
넣어주므로 컨텍스트가 안 갈라집니다. 상태는 `MockServerResetExtension`이 매 테스트 전에 비웁니다.

`@MockkBean`·`@SpykBean`은 정말 필요할 때만 씁니다 — 하나가 컨텍스트 하나입니다.

## 엔티티 저장은 공용 fixture로

`persistence/src/testFixtures/…/support/fixture/Fixtures.kt`(`@Component`)에 조각과 조합이 있습니다. 생성자에
`private val fixtures: Fixtures`를 추가하면 주입됩니다. **무엇이 있는지는 그 파일의 시그니처를
보세요** — 여기에 목록을 두지 않습니다. 목록은 fixture 가 바뀔 때마다 낡습니다.

**조각과 조합은 이름으로 갈립니다.** 조각은 행 하나를 만들고 엔티티 이름을 단수로 씁니다
(`workspace`, `note`, `session`). 조합은 행 여럿을 만들고 그 여럿이 이루는 상태를 이름으로
씁니다(`memberWithNote`, `noteOnly`, `addMember`). **이름만 보고 insert가 몇 줄인지 알 수
있어야 합니다.**

조합이 안 맞으면 조각을 조립하세요. 테스트가 워크스페이스나 프로젝트를 이름으로 잡아야 하거나,
노트를 여러 개 만들거나, 멤버십을 일부러 만들지 않아야 할 때가 있습니다
— 검증 대상이 멤버십을 안 보는 테스트가 그렇습니다. 조각이 있는 이유가 그것입니다.

**테스트 파일 안에 엔티티 저장 체인을 새로 만들지 마세요.** 이름만 다른 같은 체인이 파일마다
생기고, 그 사이의 차이(`saveAndFlush` vs `save`, 이름 문자열)는 **어느 테스트도 단언하지
않으면서** 옮겨 쓸 때마다 판단을 요구합니다.

**특히 공용 fixture를 그대로 되부르는 0인자 별칭을 만들지 마세요.**
`private fun saveFixture() = fixtures.memberWithNote()`가 12개 파일에 생겼고, 같은 호출이
`saveFixture`와 `fixture` 두 이름으로 갈렸을 뿐 아무것도 사지 못했습니다. 조각을 **조립하는**
헬퍼는 괜찮습니다 — 인자를 받고 본문이 있는 것이 그것입니다.

이 규약은 **DB 저장 체인**에 걸립니다. `*DocsTest`의 Command 조립처럼 DB를 안 건드리고 그 값이
문서 스니펫의 단언 대상인 자리는 해당 없습니다.

값을 단언하는 자리는 예외입니다. 이메일로 유저를 조회하는 서비스처럼 fixture의 기본값(UUID)이
테스트를 깨뜨리는 곳은 값을 명시합니다. 단언은 없지만 대상 코드가 그 열을 읽는다면 인자로
넘기고, 둘 다 아닐 때만 기본값에 맡깁니다 — 그리고 **왜 안 읽히는지를 fixture 쪽 KDoc에 한 줄**
남깁니다. 그 한 줄을 못 쓰겠으면 「안 읽힌다」를 확인하지 못한 것입니다.

**반대 방향도 막습니다.** fixture 기본값을 단언에 쓰면 그 값이 계약이 됩니다. 이름 정렬을 보는
테스트가 `user()`의 기본값을 단언에 실어, 기본값 한 글자가 관계없는 테스트를 깨뜨릴 수 있는
상태였습니다. 값이 주제면 그 값을 테스트 쪽에서 주세요.

단위는 Kotest가 기본이지만 절대 규칙이 아닙니다. Spring 슬라이스나 설정 검증처럼 JUnit이
자연스러운 자리는 JUnit을 씁니다. 억지로 변환하지 마세요.

**실제 외부 서비스를 부르는 테스트를 두지 않습니다.** 태그로 격리한 opt-in 스모크 테스트도
마찬가지입니다. 평소에 안 도니 썩고, 태그 필터를 누가 건드리면 env가 없어 스킵이 아니라
실패하며, 돌면 실제 API 비용이 나갑니다. 외부 연동은 `MockWebServer`로 검증합니다.

`IT`는 "느린 것"이지 "`AbstractIntegrationTest`를 상속한 것"이 아닙니다. 실제 소켓만 쓰고
DB가 필요 없으면 기반 클래스 없이 `IT`입니다 — 외부 API를 실제 소켓으로 부르는 통합 테스트가
그렇습니다. PostgreSQL을 억지로 붙이지 않습니다.

## 외부 HTTP는 MockWebServer만

외부 API 상대를 목킹할 때 **`MockWebServer`를 씁니다. `MockRestServiceServer`를 쓰지 않습니다.**

`MockRestServiceServer`는 `ClientHttpRequestFactory`를 목으로 갈아끼웁니다. 소켓을 안 타므로
HTTP 버전 협상과 커넥션, 실제 직렬화를 원리적으로 못 봅니다.

그래서 놓치는 것이 프로토콜 계층의 결함입니다 — 평문 대상에 h2c 업그레이드를 시도하다 첫
요청이 본문 없이 나가는 종류는 목으로는 **원리적으로** 안 보이고, 그 대책(HTTP/1.1 고정)이
바로 목으로 대체되는 factory 안에 있어서 수정이 도는지 확인할 방법조차 없습니다.

"순수 로직만 예외" 같은 카브아웃을 두지 않습니다. 판단이 가장 어려운 순간에 판단을 요구합니다.

응답만 `enqueue`하고 넘어가지 마세요. `takeRequest()`로 실제 도착한 요청을 단언해야 본문
유실이 잡힙니다.

## 무엇이 보이고 무엇이 안 보이나

CI는 PR과 `dev`·`main` push에서 `spotlessCheck`를 돌지만 테스트는 저장소 변수 `CI_TESTS=true`일 때만
돌고 평소엔 `bootJar`만 만듭니다(동작은 `.github/workflows/ci.yml`이 정본). **그것이 아래를 덮어주지는 않습니다.**

spotless target은 `src/**/*.kt`와 `*.gradle.kts`, 그리고 `build-logic/`(규약 플러그인)뿐입니다.
`deploy/`는 포맷 검사 대상이 아닙니다. `ApplicationYamlTest`는 `taskdef.json`의 필수 환경변수·시크릿 이름을,
`OtelTraceSamplerTest`는 Dockerfile·태스크 정의의 샘플러 설정을 검사하지만, 배포 파일 전체의 유효성과 실제 기동은 보장하지 않습니다.

**`./gradlew spotlessCheck build` 초록불이 "검증 끝"이 아닙니다.**

prod 설정은 `application.yml` 안의 한 문서이고 `ApplicationYamlTest`가 네 문서를 전부 읽습니다.
중복 키와 프로필 활성화 규칙, **dev 문서의** `management`, 기본값 없는 환경변수를 `taskdef.json`이
주는지는 검사가 봅니다 — prod 문서의 값은 `app.metrics.test-workspace-ids` 기본값 말고는 아무도 안 봅니다. 테스트는 전부 `@ActiveProfiles("test")`라 prod 문서가 **활성화되지는**
않습니다.

이 파일들에 "일반적으로 좋은 값"을 추정으로 넣지 않습니다. 넣었으면 배포 후 무엇을 보고
확인할지를 PR의 Impact에 적습니다. 이런 파일의 오설정은 한 신호만 조용히 죽이고 나머지는
멀쩡해서, 배포 뒤에 무엇을 볼지 정해두지 않으면 원인을 찾는 데 오래 걸립니다.
- JUnit 통합 테스트의 값·예외 검증은 AssertJ `assertThat` / `assertThatThrownBy`입니다.
- `@DisplayName`을 쓰지 않습니다. Kotlin backtick 한글 메서드명으로 의도를 씁니다. 모든 테스트 이름(Kotest 스펙 명칭 포함)은 한글입니다.

## 무엇을 테스트하나

Getter/Setter나 보일러플레이트에 대한 의미 없는 테스트는 쓰지 않습니다 (YAGNI).
아래 셋에 집중합니다.

| 영역 | 무엇을 |
|---|---|
| 동시성 | 비관적 락 획득, 데이터 누수 방지 |
| 분기 흐름 | 멱등성·레이트 리밋의 엣지 케이스 |
| 핵심 흐름 | API 진입부터 백그라운드 Worker 접수까지를 잇는 인수 테스트 |

### 소스를 거울처럼 되읽는 테스트를 두지 않습니다

**실패할 수 없는 테스트는 통과해도 아무것도 보증하지 않습니다.** 스스로 물어보세요. *이 테스트가
빨개지려면 무엇이 잘못돼야 하나?* 답이 "선언을 고치면"이면 거울입니다.

자주 나오는 둘입니다.

- **스키마·설정을 되읽는 테스트.** 마이그레이션이 만든 테이블·인덱스가 마이그레이션에 적힌
  그대로인지 보는 것. 마이그레이션을 고치면 테스트도 같이 고치게 되니 회귀를 못 잡습니다
- **일회성 마이그레이션을 다시 실행하는 테스트.** 백필은 이미 프로덕션에서 돌았고 Flyway
  체크섬이 동결합니다. 고칠 수 없는 것을 지키는 셈입니다

설정 테스트가 전부 거울인 것은 아닙니다. 갈림길은 선언을 되읽는가, 아니면 그 선언이 만드는
위험을 지키는가입니다. 스레드 풀 이름 하나가 Spring 기본 빈을 덮어 무관한 작업과 풀을 공유하게 되는
것처럼, 프로퍼티만 봐서는 안 보이는 결과를 지키면 남깁니다.

## 커버리지는 숫자가 아니라 자리를 봅니다

하한을 두지 않습니다. 숫자로 막으면 단언 없는 테스트로 숫자를 올리게 됩니다.

```bash
./gradlew koverXmlReport     # build/reports/kover/report.xml
```

리포트를 볼 때 퍼센트가 아니라 무엇이 안 덮였는지를 봅니다. 남은 구멍은 대부분 catch 블록과
재시도 루프, 거절 경로이고, 그중 그 클래스가 존재하는 이유인 분기가 안 덮인 것만 채웁니다.

Querydsl KSP 생성물은 `annotatedBy("com.querydsl.core.annotations.Generated")`로 제외합니다.
`Q*` 글롭을 쓰지 마세요. 손으로 쓴 `QuerydslConfig`가 같이 걸립니다.

아래는 커버리지가 낮아도 그대로 둡니다. 숫자를 올리려고 손대면 위 원칙을 어기는 것입니다.

- `@Scheduled` → 서비스 1줄 위임 어댑터 (위임 대상이 덮여 있으면 충분)
- 응답 DTO·Companion 팩토리 (계약은 DocsTest·`ExposedEnumContractTest`가 잡습니다)
- Properties/Config (값 바인딩이라 단언할 로직이 없습니다)
- 단순 위임 Repository 구현

## 커밋 전

```bash
./gradlew spotlessCheck build
```

ktlint가 `build`를 게이트합니다. CI는 평소 테스트를 돌지 않으니 **로컬이 유일한 테스트입니다.**
먼저 로컬에서 돌리세요 — CI가 잡으면 이미 올린 뒤이고, 되돌리는 커밋이 하나 더 남습니다.
