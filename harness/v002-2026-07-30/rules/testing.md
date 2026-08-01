# 테스트 스택과 명명

## 무엇으로 쓰나

| 종류 | 도구 | 기반 클래스 | 접미어 |
|---|---|---|---|
| 단위 | Kotest `DescribeSpec` + MockK | — | **`Test`** |
| 단위 (Spring 설정·계약) | JUnit 5 | — | **`Test`** |
| 통합 | JUnit 5 | `AbstractIntegrationTest` | **`IT`** |
| 통합 (소켓만, DB 불필요) | JUnit 5 | — | **`IT`** |
| E2E | JUnit 5 | `AbstractE2eTest` | **`E2eTest`** |

- 통합 테스트는 대상 클래스명 + **`IT`** (`OAuth2LoginService` → `OAuth2LoginServiceIT`).
- E2E는 대상 클래스명 + **`E2eTest`** (`WorkspaceController` → `WorkspaceControllerE2eTest`).
- **`*IntegrationTest` 접미어나 대상 클래스명을 뺀 축약형을 쓰지 않습니다.** `*Spec`도 쓰지 않습니다.

**단위는 Kotest가 기본이지만 절대 규칙이 아닙니다.** Spring 슬라이스나 설정 검증처럼 JUnit이
자연스러운 자리는 JUnit을 씁니다. 억지로 변환하지 마세요.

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
| 핵심 흐름 | API 진입부터 백그라운드 Worker 접수까지의 E2E |

## 커밋 전

```bash
./gradlew spotlessCheck build
```

ktlint가 `build`를 게이트합니다. **CI가 멈춰 있어 이것을 안 돌리면 아무도 안 잡아줍니다** —
PR에 빨간불조차 안 뜹니다.
