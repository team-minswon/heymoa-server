# api 이전 — 응답 봉투 · 예외 핸들러 · 보안 체인 · 인증 컨트롤러 (I52) — 구현 기록

- 이슈: APP-982 (PRO-57-I52). 정본: docs `projects/PRO-57-…/docs/issues/PRO-57-I52-api-common-move.md`
- 이동은 `git mv` 이고 파일 내용은 한 글자도 바뀌지 않았다(패키지 불변). 바뀐 것은 `api/build.gradle.kts`·규칙 문서 2개뿐이다

## 이동 목록 (32개 → `api/src/main/kotlin/` 같은 경로)

| 묶음 | 파일 |
|---|---|
| `common/presentation/api` (`common-ownership.txt` 소속 api 전부, 26개) | `ClientIp`, `GlobalExceptionHandler`, `logging/MdcRequestFilter`, `response/{AppErrorBody,AppErrorDetail,AppErrorType,AppResponse}`, `security/{AppResponseWriter,CookieBearerTokenResolver,InternalTokenAuthenticationFilter,RestAccessDeniedHandler,RestAuthenticationEntryPoint,SecurityConfig,UserAuthenticationToken,UserPrincipal}`, `security/oauth2/*`(4), `validation/{NormalizedNotBlank,TrimmedSize,Tsid,TsidValidator}` |
| `auth/presentation/api` (6개) | `AuthController`, `AuthCookieWriter`, `DesktopAuthController`, `dto/*`(4), `security/DesktopBrowserAuthHandler` |
| `user/presentation/api/dto` (1개) | `CurrentUserInfoResponse` (`AuthSessionResponse` 가 import) |

남긴 것: `auth/presentation/scheduler/DesktopAuthCleanupScheduler`(이 묶음이 import 하지 않음), `user/presentation/api/UserController`(I32).

## 닫힘 확인

이동 묶음 32개의 `import com.heymoa.*` 123개를 분류했다: `core` 104, 묶음 안 13(+ 같은 파일의 다중 클래스 4, 최상위 함수 `clientIpOf`·`singleLine`), `api`(APP-990 이 옮긴 `DesktopLoginAdmission`) 1. **조립 모듈에 남은 파일을 가리키는 import 가 0건**이라 포트 우회·공용 계층 이동이 필요 없었다. 반대로 `realtime`·`core`·`persistence`·`infra` 에서 이동 묶음을 import 하는 곳도 0건이다.

## 빌드 설정

`api/build.gradle.kts` 에 `spring-boot-starter-security-oauth2-client`·`-resource-server`·`spring-boot-starter-webmvc` 를 더했다(컴파일러가 요구한 것만, 전부 루트가 이미 같은 버전으로 선언하는 것). `api` 의 `runtimeClasspath` `project :` 의존은 `core` 하나다. 루트는 이미 `implementation(project(":api"))`·`kover(project(":api"))` 라 바꾸지 않았다(조립에 남은 컨트롤러가 `AppResponse` 등을 계속 import — I33 이 `runtimeOnly` 로 바꾼다).

## 보안 체인 순서 (설계와 달라진 것 없음 ③)

SecurityFilterChain 은 인벤토리에 순서가 안 보여, 임시 시험(`FilterChainProxy.filterChains` 의 매처·필터 목록과 빈 이름, 커밋하지 않음)을 이동 전·후 같은 방식으로 돌렸다. 두 출력은 **람다 해시(`OAuth2AuthorizationServerConfigurer$$Lambda@…`) 한 토큰 말고 같다**: 0 actuator(health) → 1 `/internal/**` → 2 `/mcp`(조립 @Order 2) → 3 에이전트 OAuth(조립 @Order 3) → 4 any request(`SecurityConfig.securityFilterChain` @Order 4). `@Order`·매처·경로 규칙은 코드가 그대로라 STOMP 핸드셰이크가 기대는 마지막 체인(4)도 같다. 체인 4 는 `api`, 2·3 은 조립이고 APP-987(I53)이 옮긴다.

## 증거

기준 = 같은 커밋(`53426b3d`)을 별도 워크트리에서 빌드한 값.

| 기준 | 결과 |
|---|---|
| `./gradlew spotlessCheck build` (`kspCaches` 삭제 뒤) | 이동 후 `BUILD SUCCESSFUL in 3m 16s`, 3025건 실패 0. 이동 전도 3025건 |
| `:api:build` | 통과(`core` 만으로) |
| 테스트 목록 (`test-results.sh gen` 전·후 diff) | **차이 없음 — 감소·개명 0건**. 체인별 인증 요구 시험(DocsTest·ApiTest·인수·소켓 인증 IT)도 같은 결과 |
| 계약 (`contract.sh build` 전·후 → `compare`) | `계약 산출물: 차이 없음` — openapi3 `2f7b0792…a7f276`, asyncapi `56b8892c…b0a53` |
| 리스너 (`listeners.sh gen` 전·후 diff) | 같다(66줄) |
| 인벤토리 (`inventory.sh compare`, `ContextInventoryIT`) | `차이 없음` |
| 체인 순서 | 위 절. 같다 |
| 규칙 테스트 | `ModuleBoundaryRuleTest`(`같은-모듈-내(api)` 의 `DesktopAuthController` 줄: 대상·원본 모두 api)·`CommonOwnershipRuleTest`·`BoundaryRuleTest`·`PackageLayoutTest` 통과. 허용 목록 변경 없음(삭제 0줄) |
| kover | `koverXmlReport` 에 `SecurityConfig`·`AuthController` 포함 |
| 실행 jar | `BOOT-INF/lib/api.jar`(313KB) |
| `docker build -f deploy/app/Dockerfile .` | 통과 |
| 단일 jar 기동 | 임시 PostgreSQL 18·Redis, `local` 프로필, SQS 리스너 끔 — `/actuator/health` `UP`, 로그 ERROR/Exception 0줄. 무인증 `/v1/users/me`·`/internal/x` 는 401(컨테이너는 지웠다) |

## 문서

`harness/rules/architecture.md` 모듈 절과 `AGENTS.md` 경로 표에 api 소속을 적었다.

## 남은 위험·충돌 가능 파일

- `harness/rules/architecture.md` 모듈 절 한 문단과 `AGENTS.md` 경로 표 한 줄 — 형제 이슈(I32·I33·I53)가 같은 줄을 고친다
- 컨트롤러를 옮기는 I32·I33 이 `common.presentation.api.*` 를 import 하는 파일을 함께 건드린다(import 는 패키지 불변이라 줄이 안 바뀐다)
- 이동 파일의 단위/슬라이스 시험(`AbstractWebTest` 의 `@Import(SecurityConfig)` 등)은 조립 test 에 남아 있다. 모듈로 시험을 옮기는 것은 후속 이슈다
