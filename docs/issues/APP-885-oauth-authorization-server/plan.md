# OAuth 인가 서버 골격과 클라이언트 자체 등록 구현 계획

- 이슈: [APP-885](https://linear.app/minswon/issue/APP-885)
- spec: docs `origin/main:projects/PRO-54-외부-에이전트-연결/spec/APP-885/spec.md` @ `3f47951`
- 프로젝트 브랜치: `pro-54/외부-에이전트-연결` ← `dev` (2단계 server 이슈 APP-885·886·887 을 모은다. 사용자 결정)
- APP 브랜치: `feat/app-885/oauth-authorization-server` ← `pro-54/외부-에이전트-연결`
- 병합: APP → PRO 는 PR squash(`[APP-885] …`). PRO → `dev` 는 2단계 server 이슈가 끝난 뒤 최신 `dev` 로 rebase 하고 전체 검증 후 `Rebase and merge`
- 검증: `./gradlew spotlessCheck build`

로컬에는 JDK 25 가 없어 Gradle 은 docker(`eclipse-temurin:25-jdk`)로 돌린다. 단계별 명령은 같은 컨테이너 안에서 실행한다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **REST 는 그대로다.** SAS 엔드포인트는 필터가 처리해 컨트롤러가 없고, `openapi3` 생성물에 들어가지 않는다(`/mcp` 와 같은 방식). **`/mcp` 401** 은 OAuth 가 꺼져 있으면 지금처럼 `WWW-Authenticate: Bearer` 와 같은 본문이다(`AgentTokenAuthenticationFilter.rejectUnauthorized`). **로그인 성공 리다이렉트의 `returnTo` 인코딩 변경**은 web 콜백 계약에 닿는다. web 은 `searchParams` 로 디코딩된 값을 읽으므로(`app/auth/callback/page.tsx` `first(query.returnTo)`) 파라미터가 하나인 기존 주소는 같은 값이 된다 — 확인했고 어긋나지 않는다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | SAS 동작은 2026-10-05 실측(H2)이다. **PostgreSQL 에서 SAS JDBC 저장소가 도는지는 재지 않았다** — SAS 스키마 머리의 안내(`text`·`timestamptz`)를 따르고 2단계 저장 IT 로 확인한다. Claude Code 연결도 재지 않았다 → 7단계. 상한 값(60·1,000)과 정리 기준(24시간)은 사용자 결정이지 실측값이 아니다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 아래를 확인했다 — `AgentTokenAuthenticationFilter` 를 만드는 곳은 `McpSecurityConfig` 하나 · `OAuth2AuthenticationSuccessHandler` 는 `SecurityConfig` 가 쓰고 `OAuth2AuthenticationSuccessHandlerTest` 가 본다 · 쿠키 체인 `@Order(3)` 은 `SecurityConfig` 와 `McpSecurityConfig` KDoc 두 곳이 말한다 · `AbstractWebTest` 는 `SecurityConfig` 만 `@Import` 해서 새 설정이 슬라이스에 안 들어온다. 다만 SAS 스타터의 Boot 자동 구성이 슬라이스에 뜨는지는 1단계에서 DocsTest 하나로 본다 · `PackageLayoutTest` 는 `@Scheduled` 를 `presentation/scheduler/` 에 두게 한다 · `ApplicationYamlTest` 가 `application.yml` 네 문서를 모두 읽는다 · 검사는 `@ActiveProfiles("test")` 컨텍스트 한 벌이라 `application-test.yml` 에서 켜면 컨텍스트가 늘지 않는다 |
| 되돌리기 | 복구 비용은 얼마인가 | 1~6단계는 커밋 revert 로 돌아간다. 운영은 꺼진 채 배포되므로 데이터가 생기지 않는다. 되돌릴 수 없는 것은 Flyway 번호 하나다 — 새 표 셋은 기존 행을 건드리지 않고, 필요하면 뒤 마이그레이션으로 지운다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | ① Claude Code 연결은 이 이슈의 7단계에서 확인한다. ② claude.ai·ChatGPT 의 등록 모양은 운영에서 OAuth 를 켜는 날(APP-889) 확인하므로 이 plan 을 막지 않는다. 브랜치는 프로젝트 브랜치를 거치기로 사용자가 정했다. spec 의 「dev·test 프로필에서 켠다」는 이 레포의 `local`(개발자 PC)·`dev`(팀 dev 환경)·`test` 로 옮긴다. 운영(`prod`)만 꺼져 있다 |

## 무엇을 건드리나

배치는 레포 규칙대로 정한다. 바깥이 부르는 필터·체인은 `presentation`, 설정과 저장 배선은 `infra`, 판단은 `application` 이다. 도메인은 외부 에이전트 연결이 사는 `agentdelegation` 이다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `build.gradle.kts` | SAS 의존 없음 | `spring-boot-starter-security-oauth2-authorization-server` 추가(버전은 Boot BOM) |
| `src/main/resources/application.yml` | — | 공통 문서에 `agent-oauth.enabled: false`(나머지 기본값은 Properties). `local` 문서는 `enabled: true`. `dev`(랩) 문서는 값을 깔지 않는다는 규칙(`ApplicationYamlTest` 「바닥을 깔지 않는다」)이라 랩 환경 변수 `AGENT_OAUTH_ENABLED=true` 로 켠다. Boot 의 인가 서버 자동 구성 둘은 `spring.autoconfigure.exclude` 로 뺀다 — 꺼진 상태에서도 서명 키와 빈을 올리기 때문이다 |
| `src/test/resources/application-test.yml` | — | `agent-oauth.enabled: true` |
| `src/main/resources/db/migration/V{시각}__agent_oauth_authorization_server.sql` | (신규) | SAS 표 둘(`oauth2_registered_client`·`oauth2_authorization`, SAS 스키마 머리의 PostgreSQL 안내대로 `blob` → `text`, `timestamp` → `timestamptz`. `client_id` 유일 인덱스와 `state`·`registered_client_id` 인덱스)과 등록 시도 표(`agent_oauth_registration_attempts`: TSID·IP·시각, (IP, 시각)·(시각) 인덱스). SAS JDBC 저장소가 표 이름을 고정하므로 우리 복수형 관례의 예외라고 주석에 적는다 |
| `agentdelegation/infra/oauth/AgentOAuthProperties.kt` | (신규) | `@ConfigurationProperties("agent-oauth")` — 켜짐, 허용 호스트, 상한, 정리 기준. issuer·resource·메타데이터 주소는 `app.api.base-url`, web 경로는 `app.web.base-url` 에서 만든다 |
| `agentdelegation/infra/oauth/AgentOAuthStorageConfig.kt` | (신규) | 켜졌을 때만: `JdbcRegisteredClientRepository`·`JdbcOAuth2AuthorizationService`·`AuthorizationServerSettings`(issuer 고정) |
| `agentdelegation/presentation/oauth/AgentOAuthSecurityConfig.kt` | (신규) | 켜졌을 때만: 인가 서버 체인 `@Order(3)`. SAS 엔드포인트와 보호 리소스 메타데이터만 받고 세션을 쓰지 않는다. 동의 화면은 web `/oauth/consent`, 로그인 안 됨은 web `/oauth/authorize?<쿼리>` 로 보낸다. 동의 제출(`POST /oauth2/authorize`)·`/oauth2/token`·조회·철회는 거절한다. 메타데이터는 `none` 을 더하고 쓰지 않는 항목을 뺀다. 등록 검증기·변환기와 인가 요청 redirect 검증기를 끼운다 |
| `agentdelegation/presentation/oauth/AgentOAuthCookieAuthenticationFilter.kt` | (신규, 빈 아님) | `CookieBearerTokenResolver` + 기존 `JwtDecoder` 로 `access_token` 쿠키를 읽어 `UsernamePasswordAuthenticationToken(userId)` 를 세운다. SAS 인가 필터 앞(`AbstractPreAuthenticatedProcessingFilter` 앞)에 둔다 |
| `agentdelegation/presentation/oauth/AgentOAuthClientRules.kt` | (신규) | 등록 scope·redirect 규칙과 loopback 포트 무시 비교. 순수 함수로 두어 단위 시험한다 |
| `agentdelegation/presentation/oauth/AgentOAuthRegistrationLimitFilter.kt` | (신규, 빈 아님) | `POST /oauth2/register` 앞에서 상한을 보고 429 + `Retry-After` 를 낸다. 통과하면 시도를 기록한다 |
| `agentdelegation/application/AgentOAuthRegistrationLimitHandler.kt` | (신규) | IP 1시간·전체 1일 개수로 판정하고 기록한다(초대 상한 `InvitationRateLimitProperties` 와 같은 DB 개수 방식) |
| `agentdelegation/domain/AgentOAuthRegistrationAttempt.kt` 와 저장소 | (신규) | 등록 시도 행. 저장소 인터페이스는 `application`, 구현은 `infra/persistence` |
| `agentdelegation/application/CleanupUnusedAgentOAuthClientsService.kt` | (신규) | 24시간 지나고 인가 기록이 없는 등록 클라이언트와 하루 지난 시도 행을 지운다 |
| `agentdelegation/infra/persistence/AgentOAuthClientCleanupDaoImpl.kt` | (신규) | SAS 표에 대한 삭제 SQL(`JdbcTemplate`). 조회 DAO 가 아니라 정리 쓰기라 이름에 `Cleanup` 을 둔다 |
| `agentdelegation/presentation/scheduler/AgentOAuthCleanupScheduler.kt` | (신규) | 켜졌을 때만, 1시간마다 위 서비스를 부른다. 전용 풀 없이 공용 풀(짧은 삭제) |
| `agentdelegation/presentation/mcp/AgentTokenAuthenticationFilter.kt` | 401 에 `WWW-Authenticate: Bearer` | 생성자에 `resourceMetadataUrl: String?` 를 받아, 있으면 `Bearer resource_metadata="…"` 를 싣는다 |
| `agentdelegation/presentation/mcp/McpSecurityConfig.kt` | 위 필터를 만든다. KDoc 이 「쿠키 체인(3) 앞」 | `AgentOAuthProperties` 가 켜져 있으면 메타데이터 주소를 넘긴다. KDoc 순서를 (4) 로 고친다 |
| `common/presentation/api/security/SecurityConfig.kt` | 쿠키 체인 `@Order(3)` | `@Order(4)` 로 옮기고, 3 이 인가 서버 체인이라는 주석을 단다 |
| `common/presentation/api/security/oauth2/OAuth2AuthenticationSuccessHandler.kt` | `queryParam("returnTo", returnTo).build()` — 인코딩 없음 | `returnTo` 를 쿼리 값으로 인코딩해 붙인다 |
| 시험(신규·수정) | — | 아래 단계별로 적는다 |

## 순서

### 1. 로그인 복귀 쿼리 인코딩

- 바꾸는 것: `OAuth2AuthenticationSuccessHandler` 와 `OAuth2AuthenticationSuccessHandlerTest`
  - 시험 1: 파라미터 여러 개인 `returnTo`(`/oauth/authorize?response_type=code&client_id=a&code_challenge=b`)가 콜백 쿼리에서 원문으로 디코딩된다
  - 시험 2: 기존 단일 파라미터(`/invite?token=abc`) 도 디코딩하면 같은 값이다
- 검증: `./gradlew test --tests '*OAuth2AuthenticationSuccessHandlerTest*'`
- 되돌리기: 이 커밋만 revert 하면 원상복구. 나머지 단계와 독립이다

### 2. 의존·설정·저장 표

- 바꾸는 것: `build.gradle.kts`, `application.yml`·`application-test.yml`, 마이그레이션, `AgentOAuthProperties`, `AgentOAuthStorageConfig`
- 시험(`AgentOAuthStorageIT`)
  - PostgreSQL 에서 `RegisteredClient` 를 저장해 다시 읽는다
  - 주체가 `UsernamePasswordAuthenticationToken` 인 진행 중 인가 기록을 저장한다. 새로 만든 `JdbcOAuth2AuthorizationService` 인스턴스가 같은 기록을 state 로 찾는다(인스턴스 둘의 대리)
- 검증: `./gradlew test --tests '*AgentOAuthStorageIT*' --tests '*ApplicationYamlTest*' --tests '*PackageLayoutTest*'` 와 DocsTest 하나(`--tests '*WorkspaceControllerDocsTest*'`) — SAS 자동 구성이 공유 `@WebMvcTest` 슬라이스를 깨지 않는지 본다
- 되돌리기: revert. 로컬·시험 DB 에 표 셋이 남는데, 번호를 바꾸지 않고 다시 적용하면 된다

### 3. 인가 서버 체인과 인가 요청

- 바꾸는 것: `AgentOAuthSecurityConfig`, `AgentOAuthCookieAuthenticationFilter`, `AgentOAuthClientRules`(redirect 비교), `SecurityConfig` 순서
- 시험(`AgentOAuthAuthorizationServerIT`, 실제 포트). 클라이언트는 이 단계에서 저장소로 직접 넣는다
  - 인가 서버 메타데이터와 보호 리소스 메타데이터: 요청 `Host` 가 내부 주소여도 issuer·resource·`authorization_servers` 가 설정의 공개 주소다. `scopes_supported`·`S256`·`none` 이 있고, 조회·철회 항목은 없다
  - 쿠키 없는 인가 요청 → web `/oauth/authorize?<같은 쿼리>` 로 302
  - 쿠키 있는 인가 요청 → web `/oauth/consent?client_id&scope&state` 로 302
  - 두 응답 모두 `JSESSIONID` 가 없다
  - 거절: 돌아갈 주소 불일치, PKCE 없음·`plain`
  - 받음: `127.0.0.1`·`localhost` 의 다른 포트
  - 거절: 동의 제출(`POST /oauth2/authorize`)과 `/oauth2/token`
  - 쿠키 체인이 그대로인지 기존 쿠키 인증 시험 하나로 확인한다
- 검증: `./gradlew test --tests '*AgentOAuthAuthorizationServerIT*' --tests '*AuthControllerApiTest*'`
- 되돌리기: revert. 운영은 꺼져 있어 영향 없음

### 4. 클라이언트 자체 등록과 상한

- 바꾸는 것: 등록 엔드포인트 켜기(공개 등록), `AgentOAuthClientRules`(scope·redirect), 등록 변환기(scope `mcp:read`·PKCE·동의 필수), `AgentOAuthRegistrationLimitFilter`·`Handler`·시도 행과 저장소
- 시험
  - `AgentOAuthClientRulesTest`(Kotest): scope 빈 것·`mcp:read`·그 밖 / loopback·허용 https·그 밖 https·원격 http·`javascript:`
  - `AgentOAuthAuthorizationServerIT` 에 추가: 등록 성공 응답, 거절 응답
  - 같은 IT 에서 상한: 시도 행을 직접 넣어 IP 상한과 전체 상한에 닿게 한 뒤 429 + `Retry-After` 를 확인한다
  - 등록한 클라이언트로 3단계 인가 요청이 동의 화면 주소까지 간다
- 검증: `./gradlew test --tests '*AgentOAuthClientRulesTest*' --tests '*AgentOAuthAuthorizationServerIT*'`
- 되돌리기: revert

### 5. `/mcp` 401 의 메타데이터 안내

- 바꾸는 것: `AgentTokenAuthenticationFilter`, `McpSecurityConfig`
- 시험
  - `AgentTokenAuthenticationFilterIT` 에 추가: 켜진 시험 프로필에서 토큰 없는 `/mcp` 401 이 `Bearer resource_metadata="{api}/.well-known/oauth-protected-resource/mcp"` 다. 거절 다섯 가지의 본문이 같다는 기존 시험은 그대로 둔다
  - 꺼진 상태는 컨텍스트를 하나 더 띄우지 않고 본다
    - 필터 단위 시험: 주소가 없으면 `Bearer` 만 싣는다
    - `ApplicationContextRunner` 시험: `enabled=false` 면 인가 서버 체인·저장소·스케줄러 빈이 없다
- 검증: `./gradlew test --tests '*AgentTokenAuthenticationFilter*' --tests '*AgentOAuthDisabledTest*'`
- 되돌리기: revert

### 6. 쓰지 않은 등록 정리

- 바꾸는 것: `CleanupUnusedAgentOAuthClientsService`, `AgentOAuthClientCleanupDaoImpl`, `AgentOAuthCleanupScheduler`
- 시험(`CleanupUnusedAgentOAuthClientsServiceIT`)
  - 24시간 넘었고 인가 기록 없는 등록 → 지운다
  - 24시간 넘었지만 인가 기록 있는 등록 → 남긴다
  - 24시간 안 된 등록 → 남긴다
  - 하루 지난 시도 행 → 지운다
- 검증: `./gradlew test --tests '*CleanupUnusedAgentOAuthClients*' --tests '*PackageLayoutTest*'`
- 되돌리기: revert

### 7. 실제 클라이언트로 로컬 확인 (커밋 없음)

- 하는 것: 로컬 compose 로 server 를 띄운다(`local` 프로필, OAuth 켜짐). 사용자 설정을 건드리지 않게 임시 `CODEX_HOME` 과 Claude Code `--mcp-config` 를 쓴다
  - Codex CLI: `codex mcp add heymoa --url http://localhost:8080/mcp` 가 등록을 마치고 로그인 주소를 연다
  - Claude Code: 같은 주소로 등록하고 로그인 주소를 연다
  - 로그인 주소가 web `/oauth/authorize?…` 로 가는지 본다. web 경로는 아직 없어 404 여도 된다
- 검증: 위 관측을 PR 본문에 적는다. Claude Code 가 안 되면 ④ 댓글과 후속 이슈로 남긴다
- 되돌리기: 해당 없음

### 8. 경계 문서와 ADR (docs PR)

- 바꾸는 것: docs `contracts/server-agent.md` 에 「OAuth(2단계, 설정으로 켬)」 절, `adr/` 에 인가 서버 구현 선택. 번호는 그때 마지막 ADR 다음으로 정한다
- 검증: 링크 확인과 codex 검토. PR 제목에 APP 번호를 넣지 않는다. 병합 뒤 APP-885 상태를 다시 읽는다 — 브랜치 이름이 이슈를 닫을 수 있다
- 되돌리기: docs PR revert

## 마지막 관문

7단계 전에 APP 브랜치에서 `./gradlew spotlessCheck build`(docker)를 한 번 통째로 돌린다. 그 뒤 `codex exec review --base pro-54/외부-에이전트-연결` 로 P1·P2 를 고치고, PRO 브랜치로 PR 을 연다.

PRO 브랜치를 `dev` 로 합칠 때(APP-886·887 이 끝난 뒤) 최신 `dev` 로 rebase 하고 전체 검증을 다시 돌린다. CI 는 `CI_TESTS=true` 일 때만 시험을 돌므로, 로컬 전체 검증이 사실상 유일한 시험 관문이다.

## 안 하는 것

- 동의 제출 처리·위임 생성·access 토큰·digest 저장·동의 기억 끄기 — APP-886
- refresh 토큰 — APP-887
- web `/oauth/authorize`·`/oauth/consent`, 로그인 복귀 허용 목록 추가, 무한 왕복 끊기 — APP-888
- 등록 상한 값 조정과 운영 켜기 — 켜는 날(APP-889 전) 운영 관측을 보고 한다
- `mcp-security` 커뮤니티 모듈, CIMD, 토큰 조회·철회
