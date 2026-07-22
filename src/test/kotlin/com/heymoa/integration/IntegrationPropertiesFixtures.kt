package com.heymoa.integration

import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties

fun integrationProperties(
    encryptionKey: String = "test-encryption-key",
    encryptionSalt: String = "deadbeefcafebabe",
    stateKey: String = "test-state-key",
    webRedirectUri: String = "https://web.test/settings/integrations",
): IntegrationProperties = IntegrationProperties(
    encryption = IntegrationProperties.EncryptionProperties(encryptionKey, encryptionSalt),
    state = IntegrationProperties.StateProperties(stateKey),
    webRedirectUri = webRedirectUri,
    providers = mapOf(
        ToolProvider.LINEAR to IntegrationProperties.ProviderProperties(
            clientId = "linear-client",
            clientSecret = "linear-secret",
            authorizeUri = "https://linear.test/oauth/authorize",
            tokenUri = "https://linear.test/oauth/token",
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
