# APP-68 Tool OAuth 연동 구현 계획 (inline)

Spec: [2026-07-22-app-68-tool-oauth-integration-design.md](../specs/2026-07-22-app-68-tool-oauth-integration-design.md)
브랜치: `feature/app-68-lineargithub-oauth-연동-토큰-보관`. 규약: heymoa-server AGENTS.md (Service→Handler→Repo, 엔티티 캡슐화, QueryDao, Kotest 단위/IT/DocsTest 한글명).

## 파일 맵 & 태스크 (TDD, 각 태스크 끝 커밋)

### T1. 도메인 + V6 마이그레이션
- `integration/domain/ToolProvider.kt` (enum LINEAR, GITHUB)
- `integration/domain/ToolConnection.kt` (엔티티: private ctor + `create`, `updateTokens`, 필드 encaps)
- `resources/db/migration/V6__tool_connections.sql`
- 단위: `ToolConnectionTest`(Kotest) — create 불변식, updateTokens 상태 전이.

### T2. 암호화 + state codec (infra, 단위)
- `integration/infra/TokenEncryptor.kt` (Encryptors.stronger)
- `integration/infra/OAuthStateCodec.kt` (HMAC 서명 encode/decode)
- `integration/infra/IntegrationProperties.kt` (@ConfigurationProperties)
- 단위: `TokenEncryptorTest`(왕복/랜덤IV), `OAuthStateCodecTest`(서명 왕복·변조 거부).
- config 등록: `@EnableConfigurationProperties(IntegrationProperties)` (기존 등록 지점에 추가 or @ConfigurationPropertiesScan 확인).

### T3. OAuth 토큰 클라이언트 (infra)
- `integration/infra/OAuthTokenClient.kt` (RestClient) + `integration/infra/dto/TokenResponse.kt`
- `integration/application/OAuthTokenExchanger.kt`? — 클라이언트는 infra 직접. 
- IT(WireMock): `OAuthTokenClientIT` — code 교환, refresh grant, provider 오류→예외.

### T4. 리포지토리 + 저장/조회
- `integration/application/ToolConnectionRepository.kt` (+ `findByUserIdAndProvider`, `findByUserIdAndProviderForUpdate`, `deleteByUserIdAndProvider`)
- `integration/infra/persistence/ToolConnection{JpaRepository,RepositoryImpl}.kt`
- `integration/application/ToolConnectionQueryDao.kt` + Impl (Querydsl @QueryProjection `ToolConnectionStatusProjection`) — list 상태.

### T5. 연동 서비스 (application)
- `StartToolConnectionService`(authorize URL+state 생성), `CompleteToolConnectionService`(콜백: state 검증→교환→upsert 암호화), `DisconnectToolService`, `GetToolConnectionsService`(list).
- 공유 로직 Handler: `OAuthStateHandler`(encode/verify+nonce), `PersistToolConnectionHandler`(upsert 암호화) — Service→Handler→infra.
- 예외: `IntegrationNotFoundException`, `InvalidOAuthStateException`, `OAuthExchangeException`, `UnsupportedProviderException`.
- IT: 콜백 저장(암호화 확인), 재연동 upsert, disconnect, list, state 변조 거부.

### T6. Access token 발급 Handler (APP-74용)
- `GetToolAccessTokenHandler`(만료 시 refresh, 행 락, 재암호화 persist)
- IT: 만료→refresh 새 토큰 / 비만료 그대로 / 미연동 null / refresh 없음+만료 예외.

### T7. 컨트롤러 + 보안 + DocsTest
- `integration/presentation/api/IntegrationController.kt` (authorize 302, callback 302, disconnect, list) + presentation DTO.
- `SecurityConfig`: `/v1/integrations/*/callback` permitAll.
- 예외→AppErrorType 매핑 + GlobalExceptionHandler.
- `IntegrationControllerDocsTest` (authorize/callback redirect, disconnect, list, 400/404).

### T8. 검증 + 계약 미러
- `./gradlew build` green, `./gradlew openapi3`, docs 미러 갱신(신규 endpoint), application.yml/local에 integration 설정 키(placeholder) 추가.

## 성공 기준 → 테스트
- 연동/해제/만료 refresh → CompleteToolConnection IT, Disconnect IT, GetToolAccessTokenHandler IT(refresh).
- 토큰 암호화 저장 → PersistToolConnection IT에서 DB 컬럼이 원문 토큰 문자열을 포함하지 않음 assert + TokenEncryptorTest.
