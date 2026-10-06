# APP-887 OAuth refresh 토큰 교체와 재사용 감지 — 구현 순서

- 이슈: [APP-887](https://linear.app/minswon/issue/APP-887)
- spec: docs `origin/main:projects/PRO-54-외부-에이전트-연결/spec/APP-887/spec.md` @ `ed44eb2`
- 프로젝트 브랜치: `pro-54/외부-에이전트-연결` ← `dev` (지금 `4ba6bc91`, APP-885·886 포함)
- APP 브랜치: `feat/app-887/oauth-refresh-rotation` ← `pro-54/외부-에이전트-연결`
- 병합: APP → PRO 는 squash(`[APP-887] …`), PRO → dev 는 rebase
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | 어긋나지 않는다. 토큰 응답에 `refresh_token` 이 더해지고 `grant_type=refresh_token` 을 새로 받는다. 연결 목록의 `revokeReason` enum 에 값이 하나 더해진다 — `AgentDelegationControllerDocsTest` 가 `AgentDelegationRevokeReason.entries` 로 enum 을 적으므로 openapi 에 그대로 나온다. web 은 아직 이 값을 그리지 않는다(APP-889). `contracts/server-agent.md` §1.1 의 「refresh 토큰은 아직 없다」를 이 이슈의 docs PR 에서 바꾼다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 90일·10초는 사용자 결정이다. SAS 동작(`reuseRefreshTokens` 기본 참, 공개 클라이언트 refresh 생성기 null, 옛 refresh 덮어쓰기)은 7.1.1 소스로 확인했다. 공개 클라이언트 갱신은 10/5 레포 밖 실험(H2, 인스턴스 둘)에서만 쟀다 — PostgreSQL·이 레포의 digest 저장소 위에서는 3단계 시험이 처음이다. 「0.3%」는 1시간 갱신 주기를 가정한 계산이다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 토큰 생성기는 `AgentOAuthSecurityConfig` 한 곳이 만든다. 등록 클라이언트 저장소 빈(`AgentOAuthStorageConfig.registeredClientRepository`)은 SAS 구성자, `SasAgentOAuthAuthorizations`, `AgentOAuthTestClient`, 시험 몇 개가 주입받는다 — 감싼 것도 같은 타입이라 그대로다. `AgentDelegationRevokeReason` 은 `AgentDelegation.revoke` 를 부르는 두 곳(본인 회수, 멤버십 종료)과 노출 enum 시험·DocsTest 가 쓴다. `AgentOAuthTokenFlowIT` 의 「refresh 토큰은 주지 않는다」 단언은 이 이슈에서 뒤집힌다. 정리의 `deleteFinishedAuthorizations` 를 부르는 곳은 정리 서비스 하나다 |
| 되돌리기 | 복구 비용은 얼마인가 | 데이터가 남는 것은 1단계 마이그레이션(새 표 하나)뿐이고 기존 행을 바꾸지 않는다. 운영은 OAuth 가 꺼져 있어 행이 생기지 않는다. 나머지는 커밋 revert 로 돌아간다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 「Codex·Claude Code 의 갱신 재시도 간격」은 아직이다. 5단계 로컬 확인에서 본다. 아래 「Codex 로 갱신 일으키기」의 방법 선택은 그때 사용자에게 묻는다 |

**spec 에 적지 않은 구현 사실 둘.**

- **`codex mcp` 하위 명령은 MCP 서버에 붙지 않는다**(`list`·`get`·`add`·`remove`·`login`·`logout`). Codex 가 저장한 refresh 로 스스로 갱신하는 것은 모델을 부르는 세션(`codex exec`)에서만 일어나고, 그 세션은 사용자의 Codex 로그인을 써야 한다. 그래서 5단계는 Codex 가 받아 저장한 refresh 로 curl 갱신을 하는 것을 기본으로 두고, 실제 Codex 세션은 사용자가 허락할 때만 한다(임시 `CODEX_HOME` 에 로그인을 옮기지 않는다).
- **위임 판정을 인가 기록 id 로도 할 수 있어야 한다.** 지금 `ResolveAgentDelegationHandler.resolve` 는 토큰 원문에서 시작한다. 갱신은 refresh 로 찾은 인가 기록에서 시작하므로, 자격 → 위임 → 멤버십 판정을 인가 기록 id 로 부르는 메서드로 떼고 `resolve` 가 그것을 쓰게 한다. 판정은 하나로 남는다.

## 무엇을 건드리나

경로 앞의 `ad/` 는 `src/main/kotlin/com/heymoa/agentdelegation/` 이다.

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| `src/main/resources/db/migration/V{시각}__agent_oauth_retired_refresh_tokens.sql` | (신규) | `agent_oauth_retired_refresh_tokens(token_digest PK, authorization_id, retired_at, expires_at)` 와 `expires_at` 인덱스 |
| `ad/domain/AgentDelegation.kt` | 회수 사유 `USER`·`MEMBERSHIP_ENDED` | `REFRESH_TOKEN_REUSED` 추가 |
| `ad/application/AgentOAuthStorageRepository.kt` (+ Impl) | 인가 기록 잠금(state·코드)과 정리 | refresh 로 잠금, 「바뀐 refresh」 기록·조회·만료 행 정리를 더한다. 「토큰이 끝난 기록」 조건에 refresh 만료를 넣는다. 「바뀐 refresh」 표도 SAS 옆 표라 같은 `JdbcTemplate` 저장소에 둔다 — 엔티티를 따로 만들지 않는다 |
| `ad/application/CleanupAgentOAuthStorageService.kt` | 정리 다섯 갈래 | 「바뀐 refresh」 만료 행 정리를 더한다 |
| `ad/application/AgentTokenCodec.kt` | `hm_`·`hmo_` | `OAUTH_REFRESH_PREFIX = "hmr_"` 와 `oauthRefreshToken()` |
| `ad/infra/oauth/AgentOAuthAccessTokenGenerator.kt` → `AgentOAuthTokenGenerator.kt` | access 만, refresh 는 null | refresh 도 만든다(`hmr_`, `refreshTokenTtl`). 이름을 바꾼다 |
| `ad/infra/oauth/AgentOAuthProperties.kt` | `accessTokenTtl`·`authorizationRetention` 등 | `refreshTokenTtl`(90일), `refreshReuseGrace`(10초) |
| `ad/infra/oauth/AgentOAuthRegisteredClients.kt` | (신규) | 등록 클라이언트 저장소를 감싸 읽은 클라이언트의 토큰 설정을 `reuseRefreshTokens=false` 로 덮는다. 저장은 그대로 넘긴다 |
| `ad/infra/oauth/AgentOAuthStorageConfig.kt` | JDBC 등록 저장소 그대로 | 위 감싼 것을 빈으로 |
| `ad/presentation/oauth/PublicClientRefreshAuthentication.kt` | (신규) | 토큰 엔드포인트 클라이언트 인증의 변환기·처리기 둘. `grant_type=refresh_token` + `client_id` 만(비밀·`Authorization` 헤더 없음)이고, 등록 인증 방식이 `none` 인 클라이언트만 인증한다 |
| `ad/presentation/oauth/SerializedRefreshTokenProvider.kt` | (신규) | SAS 갱신 처리를 감싼다. 트랜잭션 → refresh digest 로 잠금 → 현재 refresh 면 위임 판정 → SAS 갱신 → 옛 digest 기록. 아니면 「바뀐 refresh」 판정(유예·회수). 거절도 커밋한 뒤 다시 던진다 |
| `ad/application/AgentOAuthRefreshHandler.kt` | (신규) | 갱신의 application 판단: 인가 기록 id 로 위임이 살았나, 옛 refresh 기록, 바뀐 refresh 가 다시 왔을 때 유예·회수(`REFRESH_TOKEN_REUSED`, WARN). 회수는 위임 행을 잠그고 쓴다(기존 회수와 같다) |
| `ad/application/ResolveAgentDelegationHandler.kt` | 토큰 원문 → 자격 → 위임 판정 | 자격 이후 판정을 `resolveByOAuthAuthorization(authorizationId, now)` 로 떼어 갱신 쪽과 나눠 쓴다 |
| `ad/presentation/oauth/AgentOAuthSecurityConfig.kt` | 코드 교환만 잠금 감싸기 | 클라이언트 인증에 위 변환기·처리기, 갱신 처리를 잠금 감싸기로 교체 |
| `ad/presentation/oauth/AgentOAuthTokenEndpointHandler.kt` | 발급 INFO·코드 재사용 WARN | 발급 로그에 `grantType` 을 싣는다 |
| 시험 | `AgentOAuthTokenFlowIT` 등 | 아래 단계마다 |

**배치를 여기서 정한 것.**

- 갱신의 위임 판정·회수는 application 핸들러(`AgentOAuthRefreshHandler`)가 하고, SAS 를 감싸는 일(잠금·트랜잭션·SAS 호출)은 presentation 의 감싸기가 한다 — 886 의 코드 교환 감싸기와 같은 나눔이다.
- 「바뀐 refresh」 표는 엔티티 없이 `AgentOAuthStorageRepository` 의 `JdbcTemplate` 으로 다룬다. 인가 기록 잠금과 같은 트랜잭션에서 같이 쓰이는 SAS 옆 표라서다.

## 순서

### 1. 저장 토대와 회수 사유

- 바꾸는 것: 마이그레이션, `REFRESH_TOKEN_REUSED`, 저장소의 refresh 잠금·「바뀐 refresh」 기록·조회·정리, 「토큰이 끝난 기록」 조건, 정리 서비스, `ExposedEnumContractTest`
- 시험(`CleanupAgentOAuthStorageServiceIT` 에 더함)
  - refresh 가 살아 있는 기록은 access 가 끝난 지 하루가 지나도 남는다
  - refresh 까지 끝난 지 하루 지난 기록은 지운다
  - 원래 만료가 지난 「바뀐 refresh」 행은 지우고 아직인 행은 남긴다
- 검증: `./gradlew test --tests '*CleanupAgentOAuthStorageServiceIT' --tests '*ExposedEnumContractTest' --tests '*AgentDelegationControllerDocsTest'`
- 되돌리기: 코드는 revert. 마이그레이션은 뒤 마이그레이션으로 표를 지운다

### 2. refresh 발급과 늘 교체

- 바꾸는 것: `AgentOAuthTokenGenerator`(이름 바꿈, refresh 생성), `AgentTokenCodec`, 설정 둘, `AgentOAuthRegisteredClients` 와 빈
- 시험
  - `AgentOAuthTokenFlowIT`: 코드 교환 응답에 `hmr_` refresh 가 실린다(기존 「refresh 없음」 단언을 뒤집는다)
  - `AgentOAuthStorageIT`: SAS 기본 토큰 설정(`reuseRefreshTokens=true`)으로 저장한 등록을 읽으면 `false` 로 나온다. 저장된 행은 그대로다
- 검증: `./gradlew test --tests '*AgentOAuthTokenFlowIT' --tests '*AgentOAuthStorageIT' --tests '*AgentOAuthAuthorizationServerIT'`
- 되돌리기: 이 커밋 revert

### 3. 공개 클라이언트의 갱신

- 바꾸는 것: `PublicClientRefreshAuthentication`(변환기·처리기)과 구성 연결. 이 단계에서는 SAS 갱신 처리를 그대로 쓴다
- 시험(`AgentOAuthTokenFlowIT`)
  - 코드 교환으로 받은 refresh 로 `client_id` 만 실어 갱신하면 새 access·refresh 를 받고, 둘 다 바뀌며, 이전 access 는 `/mcp` 401 이다
  - 885·886 기간처럼 기본 토큰 설정으로 등록된 클라이언트도 교체된다
  - 등록되지 않은 `client_id` 는 401, 기밀(`client_secret_basic`) 클라이언트의 `client_id` 만 실은 갱신은 401 이다
- 검증: `./gradlew test --tests '*AgentOAuthTokenFlowIT'`
- 되돌리기: 이 커밋 revert. 갱신이 다시 401 이 된다

### 4. 갱신 잠금·위임 판정·재사용 감지

- 바꾸는 것: `ResolveAgentDelegationHandler` 판정 떼기, `AgentOAuthRefreshHandler`, `SerializedRefreshTokenProvider` 와 구성 교체, 발급 로그의 `grantType`
- 시험
  - `AgentOAuthTokenFlowIT`
    - 바뀐 refresh 를 유예 뒤 다시 쓰면(「바뀐 refresh」 행의 `retired_at` 을 당겨 만든다) 위임이 `REFRESH_TOKEN_REUSED` 로 회수되고, 그 위임의 access 는 `/mcp` 401, refresh 는 `invalid_grant` 다
    - 유예 안에 다시 쓰면 `invalid_grant` 지만 위임은 살아 있다
    - 같은 refresh 를 동시에 두 번 보내면 하나만 200 이고 위임은 살아 있다(`runConcurrently`)
  - `ResolveAgentDelegationHandlerIT` 또는 흐름 IT: 회수·유휴 만료·멤버십 종료된 위임의 refresh 는 `invalid_grant` 다
  - DB 쿼리: 인가 기록과 「바뀐 refresh」 표에 refresh 원문이 없다
- 검증: `./gradlew test --tests '*AgentOAuthTokenFlowIT' --tests '*ResolveAgentDelegationHandlerIT' --tests '*AgentTokenAuthenticationFilter*' --tests '*PackageLayoutTest'`
- 되돌리기: 이 커밋 revert. 갱신은 되지만 재사용을 감지하지 않는다

### 5. 로컬 확인과 계약 문서

- 로컬 compose 에 같은 DB 를 쓰는 server 두 대를 띄운다(886 과 같은 구성). access 수명을 1분으로 줄인다(`AGENT_OAUTH_ACCESS_TOKEN_TTL=PT1M`)
  - curl 로 갱신을 A·B 번갈아 보내 이어지는지, 같은 refresh 를 두 대에 동시에 보내 하나만 받는지 본다
  - Codex CLI 0.160 으로 실제 로그인(임시 `CODEX_HOME`)한 뒤, Codex 가 저장한 refresh 로 curl 갱신이 되는지 본다
  - Codex 가 스스로 갱신하는 것까지 보려면 사용자의 Codex 로그인으로 `codex exec` 세션을 열어야 한다 — 사용자에게 묻고 허락할 때만 한다. 이때 재시도 간격(spec 열린 질문)도 서버 로그로 본다
- `./gradlew clean test --tests '*DocsTest' openapi3` 를 이 브랜치와 기준(`4ba6bc91`)에서 돌려 변경분만 docs 미러에 얹는다(886 과 같은 방법). `contracts/server-agent.md` §1.1, `contracts/README.md`, ADR-0025 를 고쳐 docs PR 을 연다. 미러가 server 보다 먼저 병합된다

## 마지막 관문

4단계 뒤, PR 을 올리기 전에 `./gradlew spotlessCheck build` 를 docker(`eclipse-temurin:25-jdk`)에서 한 번 통째로 돌린다. CI 는 `CI_TESTS` 가 꺼져 있으면 테스트를 돌지 않으므로 이 실행이 유일한 전체 시험이다.

기준(`4ba6bc91`)에서 이미 실패하는 2개(`RecordExpiredAnalysisRequestsHandlerIT`·`DeleteNoteServiceIT`, Linux 나노초 시각 문제)만 실패하면 PR 에 그대로 적는다. 그 사이 dev 에 수정이 들어갔으면 PRO 브랜치를 먼저 rebase 한다.

PR 전에 `codex exec review -c model_reasoning_effort="high" --base origin/pro-54/외부-에이전트-연결` 을 돌려 P1·P2 를 고친다.

## 안 하는 것

- 연결 화면의 회수 사유 표시 — APP-889
- web 동의 화면, web openapi 사본·`pnpm orval` — APP-888
- 토큰 철회·조회 엔드포인트, 갱신으로 위임 유휴 만료 미루기 — spec 「범위 밖」
- 위의 나노초 시험 실패 고치기 — 이 이슈와 무관하다
