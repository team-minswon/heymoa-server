package com.heymoa.integration

import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties

fun integrationProperties(
    encryptionKey: String = "test-encryption-key",
    encryptionSalt: String = "deadbeefcafebabe",
    stateKey: String = "test-state-key",
    webRedirectUri: String = "https://web.test/settings/integrations",
    // 실제 소켓을 타는 테스트가 MockWebServer 주소를 꽂습니다. 기본값이 실존하지 않는
    // 도메인인 것은 나머지 테스트가 네트워크를 안 탄다는 뜻입니다.
    linearTokenUri: String = "https://linear.test/oauth/token",
): IntegrationProperties = IntegrationProperties(
    encryption = IntegrationProperties.EncryptionProperties(encryptionKey, encryptionSalt),
    state = IntegrationProperties.StateProperties(stateKey),
    webRedirectUri = webRedirectUri,
    providers = mapOf(
        ToolProvider.LINEAR to IntegrationProperties.ProviderProperties(
            clientId = "linear-client",
            clientSecret = "linear-secret",
            authorizeUri = "https://linear.test/oauth/authorize",
            tokenUri = linearTokenUri,
            scopes = listOf("read", "write"),
            redirectUri = "https://api.test/v1/integrations/LINEAR/callback",
        ),
        ToolProvider.GITHUB to IntegrationProperties.ProviderProperties(
            clientId = "github-client",
            clientSecret = "github-secret",
            authorizeUri = "https://github.test/login/oauth/authorize",
            tokenUri = "https://github.test/login/oauth/access_token",
            scopes = listOf("repo"),
            redirectUri = "https://api.test/v1/integrations/GITHUB/callback",
        ),
    ),
)
