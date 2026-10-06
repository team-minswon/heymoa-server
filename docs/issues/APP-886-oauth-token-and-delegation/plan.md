# APP-886 동의로 만든 위임과 OAuth access 토큰 발급 — 구현 순서

- 이슈: [APP-886](https://linear.app/minswon/issue/APP-886)
- spec: docs `origin/main:projects/PRO-54-외부-에이전트-연결/spec/APP-886/spec.md` @ `126438b`
- 프로젝트 브랜치: `pro-54/외부-에이전트-연결` ← `dev` (지금 `5410ca71`, APP-885 포함)
- APP 브랜치: `feat/app-886/oauth-token-and-delegation` ← `pro-54/외부-에이전트-연결`
- 병합: APP → PRO 는 squash(`[APP-886] …`), PRO → dev 는 rebase
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. `GET /v1/agent-delegations` 응답(`AgentDelegationResponse`)의 `tokenHint` 는 이미 `String?` 이고, `credentialKind` 와 동의 API 셋은 더하기만 한다. 지금 web 이 읽는 필드는 그대로다. `contracts/server-agent.md` §1.1 은 「동의 제출·`/oauth2/token` 은 403」이라 적혀 있어 이 이슈의 docs PR 에서 바꾼다(8단계) |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 1시간·5분·1일은 사용자 결정이고 실측이 아니다. SAS 동작은 7.1.1 소스로 확인했다: 동의 처리의 state·주체 검사와 `access_denied`, 코드 재사용 무효화, `TokenSettings.builder()` 기본(SELF_CONTAINED·5분), 등록 변환기가 토큰 설정을 바꾸지 않음. digest 로 감싼 저장소는 10/5 H2 실험에서만 쟀다 — PostgreSQL 에서는 1단계 시험이 처음이다. `resource` 는 10/5 로컬에서 Claude Code·Codex 가 보내는 것을 봤다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | `ResolveAgentDelegationHandler.resolve` 의 호출자는 `AgentTokenAuthenticationFilter` 하나다(단위 시험 `AgentTokenAuthenticationFilterTest` 는 핸들러를 목으로 쓴다 — 시그니처가 그대로라 안 바뀐다). `AgentCredential` 생성은 `CreateAgentDelegationService` 하나다. `AgentCredentialKind` 는 `AgentDelegationQueryDaoImpl` 의 조인 조건 하나가 쓴다. `OAuth2AuthorizationService` 빈은 SAS 구성자가 빈으로 찾고, 시험 셋(`AgentOAuthStorageIT`·`CleanupUnusedAgentOAuthClientsServiceIT`·`AgentOAuthDisabledTest`)이 주입받는다. `CleanupUnusedAgentOAuthClientsService` 는 스케줄러와 IT 하나가 부른다. 새 컨트롤러는 `AbstractWebTest` 의 `@MockkBean` 목록에 의존을 더해야 하고, 새 노출 enum 은 `ExposedEnumContractTest`, 새 예외는 `BaseExceptionMappingTest` 가 잡는다 |
| 되돌리기 | 복구 비용은 얼마인가 | 데이터가 남는 것은 2단계의 마이그레이션 하나다(열·인덱스 추가, NOT NULL 풀기 — 기존 행 값은 그대로). 운영은 OAuth 가 꺼져 있어 OAuth 자격 행도 인가 기록도 생기지 않는다. 나머지 단계는 커밋 revert 로 돌아간다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 「SAS 저장소가 JPA 트랜잭션에 함께 드는가」는 1단계 시험으로 답한다. 들지 않으면 3단계(허락) 순서를 다시 정하기 전에 멈추고 알린다. 나머지 둘(claude.ai·ChatGPT 의 `resource`, 위임이 쌓이는 모양)은 운영에서 확인한다 |

**spec 에 없던 구현 사실 하나.** SAS 동의 처리는 토큰 문맥에 「인가 서버 문맥」(`AuthorizationServerContextHolder`)을 넣는데, 빌더가 null 을 거부한다(`OAuth2TokenContext.AbstractBuilder.put`). SAS 체인 밖의 쿠키 체인 컨트롤러에서 부르면 바로 실패한다. 그래서 동의를 처리하는 infra 구현이 호출 동안 issuer 와 `AuthorizationServerSettings` 로 그 문맥을 세우고 끝나면 지운다. 설계는 바뀌지 않는다 — spec 의 「SAS 동의 처리를 그대로 부른다」를 지키는 방법이다.

## 무엇을 건드리나

경로 앞의 `ad/` 는 `src/main/kotlin/com/heymoa/agentdelegation/` 이다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V{시각}__agent_oauth_tokens.sql` | (신규) | `agent_credentials`: `token_digest`·`token_hint` NULL 허용, `oauth_registered_client_id`·`oauth_authorization_id` 추가, 종류별 CHECK, `oauth_authorization_id` 유일·`oauth_registered_client_id` 인덱스. `oauth2_authorization`: `authorization_code_value`·`access_token_value` 인덱스, `created_at timestamptz default now() not null` |
| `ad/domain/AgentCredential.kt` | `PERSONAL_TOKEN` 만, digest·hint NOT NULL | `OAUTH` 종류와 `oauth(...)` 팩토리, OAuth 두 열. digest·hint 는 nullable |
| `ad/application/AgentCredentialRepository.kt` (+ `infra/persistence/…Impl`·`…JpaRepository`) | 저장·digest 로 찾기 | `findByOauthAuthorizationId` 추가 |
| `ad/infra/persistence/AgentDelegationQueryDaoImpl.kt` · `application/dto/AgentDelegationDtos.kt` · `presentation/api/dto/AgentDelegationResponses.kt` | 개인 토큰 자격만 조인, 종류 없음 | 종류를 가리지 않고 조인, `credentialKind` 를 Projection·Result·Response 에 싣는다 |
| `ad/infra/oauth/DigestOAuth2AuthorizationStore.kt` | (신규) | `JdbcOAuth2AuthorizationService` 를 감싸 코드·토큰 값을 `sha256:` 표지 + hex 로 저장하고 찾는다. 표지가 있으면 다시 바꾸지 않는다. state 는 원문 |
| `ad/infra/oauth/AgentOAuthStorageConfig.kt` | JDBC 저장소 그대로 | 인가 저장소 빈을 위 감싼 것으로, 저장하지 않는 동의 저장소 빈(`OAuth2AuthorizationConsentService`), 토큰 생성기 빈을 더한다 |
| `ad/infra/oauth/AgentOAuthAccessTokenGenerator.kt` | (신규) | access 토큰만 만든다 — `hmo_` + 32바이트 base64url, 수명은 설정. 그 밖의 종류(refresh 포함)는 null |
| `ad/infra/oauth/AgentOAuthProperties.kt` | `enabled`·등록 상한·정리 | `accessTokenTtl`(1시간), `authorizationRetention`(1일) 추가 |
| `ad/application/AgentOAuthAuthorizations.kt` | (신규) | application 이 SAS 를 모르게 두는 인터페이스: 진행 중 동의 조회, 허락, 거절, access 토큰으로 살아 있는 인가 기록 id 찾기. 결과 DTO 는 같은 파일 |
| `ad/infra/oauth/SasAgentOAuthAuthorizations.kt` | (신규) | 위 인터페이스의 SAS 구현. `OAuth2AuthorizationConsentAuthenticationProvider` 를 직접 만들어 부르고, 호출 동안 인가 서버 문맥을 세운다. 돌아갈 주소는 SAS `sendAuthorizationResponse` 와 같은 방식(`code`, 인코딩한 `state`, `build(true)`)으로 만든다 |
| `ad/application/GetAgentOAuthConsentService.kt` · `ApproveAgentOAuthConsentService.kt` · `DenyAgentOAuthConsentService.kt` | (신규) | 조회 / 허락(잠금 → 멤버 확인 → 위임 생성 → SAS 허락 → OAuth 자격 저장, 한 트랜잭션) / 거절 |
| `ad/application/exception/AgentOAuthRequestNotFoundException.kt` · `common/presentation/api/response/AppErrorType.kt` · 예외 핸들러 | (신규) / 오류 코드 목록 | `AGENT_OAUTH_REQUEST_NOT_FOUND`(404)와 그 매핑 |
| `ad/presentation/api/AgentOAuthConsentController.kt` · `dto/AgentOAuthConsent*.kt` | (신규) | `GET /v1/agent-oauth/consent`, `POST …/approve`, `POST …/deny`. `agent-oauth.enabled` 일 때만 등록 |
| `ad/presentation/oauth/AgentOAuthSecurityConfig.kt` | 인가 요청 검증(redirect·scope), 기본 scope | 「동의 필요」 판정을 항상 참으로, 인가 요청 검증에 `resource` 를 더하고, 토큰 요청 변환기를 감싸 `resource` 를 본다 |
| `ad/presentation/oauth/AgentOAuthClosedEndpointsFilter.kt` | `/oauth2/token` 을 닫음 | `/oauth2/token` 을 목록에서 뺀다. `POST /oauth2/authorize` 는 계속 닫는다 |
| `ad/presentation/oauth/AgentOAuthClientRules.kt` · `AgentOAuthResourceChecks.kt` | redirect 규칙 | `resource` 판정 하나(`isAcceptableResource` — 없으면 통과, 있으면 모든 값이 `{api}/mcp`)를 규칙 객체에 더하고, 인가 요청 검증기와 토큰 요청 변환기로 끼우는 모양은 `AgentOAuthResourceChecks`(신규)가 맡는다 |
| `ad/presentation/oauth/AgentOAuthTokenEndpointHandler.kt` | (신규) | 토큰 엔드포인트 응답은 SAS 기본 그대로 두고 발급 INFO·코드 재사용 WARN 로그만 남긴다 |
| `ad/application/ResolveAgentDelegationHandler.kt` | 자격 digest → 위임 | 접두어로 가른다: `hm_` 그대로, `hmo_` 는 `AgentOAuthAuthorizations` 로 인가 기록 id → OAuth 자격 → 위임. 그 뒤는 공용. `AgentOAuthAuthorizations` 는 꺼진 환경에 빈이 없어 nullable 로 받는다 |
| `ad/application/AgentOAuthClientRepository.kt` → `AgentOAuthStorageRepository.kt` (+ Impl) | 쓰지 않은 등록만 지움 | 이름을 바꾸고(등록 클라이언트와 인가 기록을 같이 다룸), 지우는 셋(동의 전 기록, 교환 안 된 기록과 그 자격·위임, 토큰이 끝난 기록)을 더한다. 등록 판정에 「OAuth 자격 없음」을 더한다 |
| `ad/application/CleanupUnusedAgentOAuthClientsService.kt` → `CleanupAgentOAuthStorageService.kt` · `presentation/scheduler/AgentOAuthCleanupScheduler.kt` | 등록·시도 정리 | 이름을 바꾸고 위 정리를 같은 트랜잭션에서 부른다. 로그는 건수가 0 이 아닐 때만 |
| 시험 | 885 의 OAuth 시험들 | 아래 단계마다 적는다. 인가 흐름 IT 는 885 의 `AgentOAuthAuthorizationServerIT` 와 같은 방식(실제 포트, 리다이렉트 따라가지 않음)으로 새 `AgentOAuthTokenFlowIT` 를 둔다 |

**배치를 여기서 정한 것.**

- SAS 타입은 infra 에만 둔다. application 은 `AgentOAuthAuthorizations` 인터페이스만 안다 — `TokenProvider`·`MergedAudioStore` 와 같은 관례다.
- 동의 API 는 쿠키 체인(`@Order(4)`)에 둔다. 인가 서버 체인에 넣으면 주체 모양이 달라지고(`UsernamePasswordAuthenticationToken`), 다른 REST API 와 다른 길을 탄다.
- 정리 SQL 은 등록 클라이언트 정리와 같은 `JdbcTemplate` 저장소에 둔다. 교환 안 된 기록은 자격 → 위임 → 인가 기록 순서로 지운다(외래 키).

## 순서

### 1. digest 저장소와 동의 저장소, 트랜잭션 전제 확인

- 바꾸는 것: `DigestOAuth2AuthorizationStore`, 저장하지 않는 동의 저장소, `AgentOAuthStorageConfig` 의 두 빈
- 시험(`AgentOAuthStorageIT` 에 더함)
  - 코드·access 토큰을 넣어 저장하면 DB 열에 원문이 없고 `sha256:` 값만 있다
  - 원문으로 `findByToken` 하면 찾는다. state 는 원문으로 찾는다
  - 읽어 온 기록을 무효 표시해 다시 저장해도 digest 가 두 번 걸리지 않는다
  - **트랜잭션 전제**: `@Transactional` 안에서 위임 저장과 인가 기록 저장 뒤 예외를 던지면 둘 다 남지 않는다
- 검증: `./gradlew test --tests '*AgentOAuthStorageIT' --tests '*AgentOAuthDisabledTest'` (docker `eclipse-temurin:25-jdk`)
- 트랜잭션 시험이 실패하면 여기서 멈추고 알린다(spec 열린 질문)
- 되돌리기: 이 커밋 revert. 저장 형식이 바뀌지만 운영은 꺼져 있어 행이 없다

### 2. 자격 표와 연결 목록의 자격 종류

- 바꾸는 것: 마이그레이션, `AgentCredential`(`OAUTH`), 자격 저장소 조회, 목록 조회·DTO·응답의 `credentialKind`, `ExposedEnumContractTest`, `AgentDelegationControllerDocsTest`
- 시험: `GetAgentDelegationsServiceIT` 에 OAuth 자격 위임이 `credentialKind=OAUTH`·`tokenHint=null` 로 나오는 경우를 더한다. CHECK 제약만 따로 보는 시험은 두지 않는다 — 마이그레이션을 되읽는 거울이다(rule `testing`)
- 검증: `./gradlew test --tests '*GetAgentDelegationsServiceIT' --tests '*AgentDelegationControllerDocsTest' --tests '*ExposedEnumContractTest' --tests '*CreateAgentDelegationServiceIT'`
- 되돌리기: 코드는 revert. 마이그레이션은 한 번 적용되면 번호를 못 옮긴다 — 뒤 마이그레이션으로 되돌린다

### 3. 동의 처리(조회·허락·거절)

- 바꾸는 것: `AgentOAuthAuthorizations`·`SasAgentOAuthAuthorizations`, 동의 서비스 셋, 새 예외와 `AppErrorType`, 「동의 필요」 판정을 항상 참으로
- 시험(서비스 IT — 인가 기록은 인가 요청 HTTP 로 만든다)
  - 허락하면 위임 하나(이름 = 등록 이름, 50자 자름), OAuth 자격 하나, 코드가 실린 `redirectUri` 가 생긴다. 다시 허락하면 404
  - 거절하면 위임이 없고 `redirectUri` 에 `error=access_denied` 와 `state` 가 실린다
  - 없는 state·다른 사람의 state 는 조회·허락·거절 모두 같은 404
  - 멤버가 아닌 워크스페이스로 허락하면 `WorkspaceNotFoundException` 이고 위임·코드가 남지 않는다
  - 같은 클라이언트의 두 번째 인가 요청도 동의 화면 주소로 간다
- 검증: `./gradlew test --tests '*AgentOAuthConsent*IT' --tests '*AgentOAuthAuthorizationServerIT' --tests '*BaseExceptionMappingTest'`
- 되돌리기: 이 커밋 revert. 토큰은 아직 닫혀 있어 나간 것이 없다

### 4. 동의 API 컨트롤러

- 바꾸는 것: `AgentOAuthConsentController`, 요청·응답 DTO, `AbstractWebTest` 목, `AgentOAuthConsentControllerDocsTest`(성공 셋, 404, 멤버 아님, 검증 400)
- 검증: `./gradlew test --tests '*AgentOAuthConsentControllerDocsTest'` 와 `./gradlew clean openapi3` 로 새 경로 셋이 생기는지 센다
- 되돌리기: 이 커밋 revert

### 5. 토큰 발급과 `resource` 검사

- 바꾸는 것: `AgentOAuthAccessTokenGenerator`, `accessTokenTtl`, `/oauth2/token` 열기, `AgentOAuthResourceChecks`(인가 요청 검증·토큰 요청 변환기), `AgentOAuthTokenEndpointHandler`(로그)
- 시험(`AgentOAuthTokenFlowIT` 신규, 실제 HTTP)
  - 허락으로 받은 코드 + `code_verifier` 로 `hmo_` 토큰, `expires_in=3600`, refresh 없음
  - 같은 코드를 다시 쓰면 `invalid_grant`
  - 인가 요청·토큰 요청에서 다른 `resource` 는 `invalid_target`, 없으면 받는다
  - 885 기간처럼 기본 토큰 설정(SELF_CONTAINED)으로 등록된 클라이언트도 `hmo_` 토큰을 받는다
  - `POST /oauth2/authorize`·토큰 조회·철회는 여전히 403
- 검증: `./gradlew test --tests '*AgentOAuthTokenFlowIT' --tests '*AgentOAuthAuthorizationServerIT'`
- 되돌리기: 이 커밋 revert. 다시 닫힌다

### 6. `/mcp` 가 OAuth 토큰을 받는다

- 바꾸는 것: `ResolveAgentDelegationHandler` 의 접두어 갈래, `AgentOAuthAuthorizations` 의 토큰 조회(만료는 넘겨받은 `now` 로, 무효 표시는 메타데이터로 본다)
- 시험
  - `ResolveAgentDelegationHandlerIT`: 개인 토큰 시험과 같은 표(회수·만료·멤버십 종료)를 OAuth 자격 위임에도 돌린다. 만료된 access 토큰, 무효 표시된 access 토큰, 자격이 없는 인가 기록은 null
  - `AgentOAuthTokenFlowIT`: 등록 → 인가 → 허락 → 토큰 → `/mcp` `tools/call` 성공과 사용 내역 기록. 코드를 다시 쓴 뒤 처음 토큰이 401. 이 흐름의 어느 응답에도 `Set-Cookie: JSESSIONID` 가 없다
- 검증: `./gradlew test --tests '*ResolveAgentDelegationHandlerIT' --tests '*AgentTokenAuthenticationFilter*' --tests '*AgentOAuthTokenFlowIT' --tests '*McpToolsIT'`
- 되돌리기: 이 커밋 revert. `hmo_` 토큰이 다시 401 이 된다

### 7. 정리

- 바꾸는 것: `AgentOAuthStorageRepository`(이름 바꿈과 지우기 셋), `CleanupAgentOAuthStorageService`(이름 바꿈), 스케줄러, `authorizationRetention`
- 시험(`CleanupAgentOAuthStorageServiceIT`, 기존 IT 이름을 바꿔 더함)
  - 1일 지난 동의 전 기록은 지우고, 1일 안 된 것은 남긴다
  - 코드가 만료되고 교환 안 된 기록은 그 자격·위임과 함께 지우고, 만료 전이면 남긴다
  - access 토큰이 끝난 지 1일 지난 기록은 지우고 자격·위임은 남긴다
  - OAuth 자격이 있는 등록은 24시간이 지나고 인가 기록이 없어도 남는다
- 검증: `./gradlew test --tests '*CleanupAgentOAuthStorageServiceIT'`
- 되돌리기: 이 커밋 revert

### 8. 로컬 확인과 계약 문서

- 로컬 compose 에 같은 DB 를 쓰는 server 두 대(포트 둘)를 띄운다. 인가 요청 A → 동의 API B → 토큰 A → `/mcp` B 를 curl 로 보내 이어지는 것을 확인한다. 885 와 같이 버리는 DB·임시 `CODEX_HOME` 을 쓴다
- Codex CLI 로 실제 로그인한다. 동의는 curl 로 허락 API 를 부르고, 받은 `redirectUri` 를 Codex 콜백에 보낸다. 받은 토큰으로 `list_projects` 가 돈다
- `./gradlew clean openapi3` 산출물의 경로 수를 세고, docs 미러 `contracts/specs/openapi3-server.yml`, `contracts/server-agent.md` §1·§1.1, ADR-0025 「결과」를 고쳐 docs PR 을 연다. 미러 PR 이 server PR 보다 먼저 병합돼야 한다
- 결과는 server PR 의 Verification 에 남긴다. 「인스턴스 둘」 완료 기준을 이렇게 바꾼 것은 착수 때 ③ 댓글로 남긴다

## 마지막 관문

7단계 뒤, PR 을 올리기 전에 `./gradlew spotlessCheck build` 를 docker(`eclipse-temurin:25-jdk`)에서 한 번 통째로 돌린다. CI 는 저장소 변수 `CI_TESTS` 가 꺼져 있으면 테스트를 돌지 않으므로 이 실행이 유일한 전체 시험이다.

PRO 브랜치 `5410ca71` 기준 전체 빌드는 이 변경과 무관한 2개(`RecordExpiredAnalysisRequestsHandlerIT`·`DeleteNoteServiceIT`, Linux 나노초 시각 문제)가 이미 실패한다. 그 둘만 실패하면 PR 에 그 사실과 dev 에서도 같다는 근거를 적는다. 그 사이 dev 에 수정이 들어갔으면 PRO 브랜치를 먼저 rebase 한다.

PR 전에 `codex exec review --base origin/pro-54/외부-에이전트-연결` 을 돌려 P1·P2 를 고친다.

## 안 하는 것

- refresh 토큰 발급·교체·재사용 감지 — APP-887
- web 동의 화면, web openapi 사본·`pnpm orval` — APP-888
- 연결 목록 화면·안내 전환 — APP-889
- 토큰 교환 때 위임 상태 재확인, 기존 OAuth 위임 다시 쓰기, 연결 이름 고치기 — spec 「범위 밖」
- 위의 나노초 시험 실패 고치기 — 이 이슈와 무관하다. 따로 제안한 작업(세션 칩)으로 둔다
