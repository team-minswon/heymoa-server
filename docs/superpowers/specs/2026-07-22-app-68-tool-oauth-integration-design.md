# APP-68 — Linear/GitHub OAuth 연동 + 토큰 보관 설계

- Linear: [APP-68](https://linear.app/minswon/issue/APP-68)
- 계약: [agent-chat-flow.md](https://github.com/team-minswon/docs/blob/main/contracts/agent-chat-flow.md) (토큰 refresh·주입 흐름)
- 선례: [APP-67 설계](2026-07-21-app-67-meeting-end-analysis-design.md) (RestClient/HttpExchange, 외부 호출), 기존 로그인 OAuth(`auth` 모듈, `common/.../oauth2`)
- 저장소: heymoa-server

## 0. 이 이슈가 구현하는 것

로그인 OAuth(Google, 인증용)와 **별개**인 **도구 연동(tool-connection) OAuth**. 이미 인증된 유저가 자기 Linear/GitHub 계정을 연동하면, 서버가 그 크리덴셜을 **암호화 저장**하고, agent 채팅(APP-74) 때 **단기 access token을 발급/갱신**해 AI에 넘길 준비를 한다. AI는 장기 크리덴셜을 절대 보관하지 않는다(agent-chat-flow.md 경계 규칙).

## Decisions (자문자답: 계약 → 기존 코드 선례 → 권장안)

| # | 결정 | 근거 |
|---|---|---|
| D1 | 로그인 `oauth2Login` 필터를 재사용하지 않고 **전용 integration OAuth 컨트롤러 + RestClient 토큰 교환** | 로그인 OAuth는 인증(세션 발급)용. 연동은 인증된 유저의 계정 링크(다른 provider·scope). 필터 체인에 엮으면 로그인 로직과 충돌. RestClient 외부 호출은 APP-67 선례(WireMock 테스트 가능) |
| D2 | 신규 `com.heymoa.integration` 모듈 (domain/application/infra/presentation) | 기존 모듈 구조 규약 |
| D3 | `ToolProvider` enum(LINEAR, GITHUB) + `ToolConnection` 엔티티. unique(userId, provider) | 유저·provider당 1 연동 |
| D4 | refresh/access token은 **AES-256-GCM 암호화 저장**. Spring Security `Encryptors.stronger(key, salt)` | spring-security-crypto 이미 classpath. GCM=랜덤 IV+무결성. 키/솔트는 env(`INTEGRATION_TOKEN_ENCRYPTION_KEY/SALT`) |
| D5 | 콜백은 **permitAll + HMAC 서명 state로 userId 복원** (+ nonce 쿠키 double-submit) | provider 리다이렉트(브라우저 top-level nav) 시점에 access_token 쿠키가 만료됐을 수 있음 → 콜백을 authenticated로 두면 401 JSON로 흐름 깨짐. 서명 state가 표준 링크 패턴. 로그인 콜백도 permitAll |
| D6 | provider access token이 refresh_token을 안 주면(그 값이 장기 토큰이면) 그대로 저장·사용, expiresAt=null(비만료) | GitHub 클래식/Linear 표준 토큰은 비만료·refresh 없음. 이상적 refresh 흐름은 refresh_token 있을 때만 작동. 일반화해 양쪽 수용 |
| D7 | access token 발급은 **Handler**(`GetToolAccessTokenHandler`), Service 아님 | APP-74 채팅 서비스가 재사용 → Service→Service 금지 규약. Handler로 위임 |
| D8 | provider 설정은 `IntegrationProperties`(@ConfigurationProperties), env 주입 | AnalysisProperties 선례 |

## 1. 도메인

**`ToolProvider`** (enum): `LINEAR`, `GITHUB`.

**`ToolConnection`** (신규 엔티티, `integration/domain`)
- `id`(13 TSID), `userId`(VARCHAR 13), `provider`(enum String)
- `encryptedRefreshToken`(TEXT, nullable — 없는 provider), `encryptedAccessToken`(TEXT), `accessTokenExpiresAt`(timestamptz, nullable = 비만료), `scope`(VARCHAR, nullable)
- private 생성자 + 정적 팩토리 `create(userId, provider, ...)`; 상태 변경은 도메인 메서드 `updateTokens(...)`
- AuditableEntity 상속. unique(userId, provider)

**V6 마이그레이션**: `tool_connections` 테이블 + unique(user_id, provider) + index(user_id).

## 2. 암호화

**`TokenEncryptor`** (`integration/infra`)
- `Encryptors.stronger(hexKey, hexSalt)` (AES-256-GCM). `encrypt(plain): String`, `decrypt(cipher): String`.
- 키/솔트는 `IntegrationProperties.encryption.{key,salt}`(env). 로그에 평문/암호문 남기지 않음.
- 단위 테스트: 왕복(encrypt→decrypt=원문), 암호문≠평문, 같은 평문 두 번 암호화 시 다른 암호문(랜덤 IV).

## 3. OAuth 토큰 클라이언트 (infra)

**`OAuthTokenClient`** (`integration/infra`, RestClient)
- `exchangeAuthorizationCode(provider, code, redirectUri): TokenResponse`
- `refreshAccessToken(provider, refreshToken): TokenResponse`
- form-encoded POST를 provider token endpoint로. `Accept: application/json`(GitHub 대비). 응답 `TokenResponse{accessToken, refreshToken?, expiresInSec?, scope?, tokenType?}`.
- provider별 authorize/token URI·client 자격은 `IntegrationProperties`에서.

## 4. State 서명

**`OAuthStateCodec`** (`integration/infra`)
- `encode(userId, provider, nonce): String` = base64url(payload) + "." + HMAC-SHA256(payload, stateKey). `decode(state): {userId, provider, nonce}` (서명 검증 실패 시 예외).
- nonce는 authorize 시 HttpOnly 쿠키(`integration_oauth_nonce`)로도 심고, 콜백에서 state.nonce == 쿠키 검사(CSRF/replay 방지). stateKey는 env.

## 5. API (presentation)

모두 `/v1/integrations` 하위.

- **`GET /v1/integrations/{provider}/authorize`** (authenticated) → 302 redirect to provider authorize URL. state(서명) + nonce 쿠키 세팅. `provider` path는 enum 검증(잘못되면 400).
- **`GET /v1/integrations/{provider}/callback?code=&state=`** (permitAll) → state 검증(서명+nonce 쿠키) → `exchangeAuthorizationCode` → `ToolConnection` upsert(암호화 저장) → 302 redirect `${integration.web-redirect-uri}?provider={provider}&status=connected|error`.
- **`DELETE /v1/integrations/{provider}`** (authenticated) → 연동 삭제. 없으면 404. (provider-side revoke는 범위 밖, Notes)
- **`GET /v1/integrations`** (authenticated) → provider별 연동 상태 목록 `[{provider, connected, scope?, connectedAt?}]` (APP-77 설정 페이지용). QueryDao로 조회.

에러: `IntegrationNotFoundException`(404), `UnsupportedProviderException`/enum 변환 실패(400), `OAuthExchangeException`(502, provider 토큰 교환 실패), `InvalidOAuthStateException`(400).

## 6. Access token 발급 (APP-74용)

**`GetToolAccessTokenHandler`** (`integration/application`, @Transactional)
- `invoke(userId, provider): String?` — 연동 없으면 null(호출측이 해당 도구 미연동으로 처리).
- 연동 있음: `accessTokenExpiresAt`이 null(비만료)이거나 여유(예: 60s) 이상 남았으면 복호화 access token 반환. 만료 임박 + refreshToken 있으면 `refreshAccessToken` → 새 토큰 재암호화·persist(행 락 `findByUserIdAndProviderForUpdate`) → 반환. refreshToken 없고 만료면 예외/`OAuthRefreshRequiredException`.
- 로그 마스킹.

## 7. 설정

`IntegrationProperties`(prefix `integration`):
- `encryption.{key,salt}` (env)
- `state.key` (env, HMAC)
- `webRedirectUri` (env, 콜백 후 프론트 복귀)
- `providers.{linear,github}.{clientId, clientSecret, authorizeUri, tokenUri, scopes(list), redirectUri}` (env)

## 8. 보안 설정

`SecurityConfig`: `/v1/integrations/*/callback`만 permitAll, 나머지 `/v1/integrations/**`는 authenticated(기존 `anyRequest authenticated`로 커버). callback을 authenticated 앞에 permitAll 추가.

## 9. 테스트

- 단위: `ToolConnection` 상태 전이, `TokenEncryptor` 왕복/랜덤IV, `OAuthStateCodec` 서명 왕복·변조 거부.
- IT(WireMock provider token endpoint): 콜백 → 연동 저장(암호화 확인: DB 컬럼이 평문 아님) / 재연동 upsert / disconnect 삭제 / `GetToolAccessTokenHandler` 만료 시 refresh 후 새 토큰 / 비만료 토큰 그대로 / 미연동 null.
- IT: state 변조/누락 시 400, nonce 불일치 400.
- DocsTest: authorize(302)·callback(302)·disconnect·list — restdocs → openapi3. (302/redirect·permitAll 문서화)
- E2E(선택): authorize→callback 왕복(WireMock).

## 성공 기준 매핑
- 연동/해제/만료 refresh 플로우 → §5 콜백·disconnect + §6 refresh Handler + IT.
- 토큰 암호화 저장 확인 → §2 + IT에서 DB 컬럼 평문 아님 assert.

## 범위 제외
- provider-side 토큰 revoke(disconnect 시), 스코프별 세밀 권한 UI(APP-77 웹), agent 채팅 실제 주입(APP-74), 다중 계정(유저·provider당 1개).
