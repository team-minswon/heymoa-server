package com.heymoa.integration

import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties

fun integrationProperties(
    encryptionKey: String = "test-encryption-key",
    encryptionSalt: String = "deadbeefcafebabe",
    stateKey: String = "test-state-key",
    webRedirectUri: String = "https://web.test/settings/integrations",
    // 실제 소켓을 타는 테스트가 MockWebServer 주소를 꽂는 자리입니다.
    // 기본값의 `.test`는 RFC 6761 예약 TLD라 해석되지 않습니다.
    linearTokenUri: String = "https://linear.test/oauth/token",
    githubTokenUri: String = "https://github.test/login/oauth/access_token",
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
            tokenUri = githubTokenUri,
            scopes = listOf("repo"),
            redirectUri = "https://api.test/v1/integrations/GITHUB/callback",
        ),
    ),
)
