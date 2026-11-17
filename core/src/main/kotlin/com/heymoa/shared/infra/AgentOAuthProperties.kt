package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "agent-oauth")
data class AgentOAuthProperties(
    /**
     * 돌아갈 주소로 받을 https 호스트입니다. loopback http 는 목록과 상관없이 받습니다. `claude.com` 은 Anthropic 이 claude.ai 와 함께 허용하라고 안내한
     * 자리입니다.
     */
    val allowedRedirectHosts: Set<String> = setOf("claude.ai", "claude.com", "chatgpt.com"),
    val registration: Registration = Registration(),
    val unusedClientTtl: Duration = Duration.ofHours(24),
    val cleanupInterval: Duration = Duration.ofHours(1),
    val accessTokenTtl: Duration = Duration.ofHours(1),
    val refreshTokenTtl: Duration = Duration.ofDays(90),
    val refreshReuseGrace: Duration = Duration.ofSeconds(10),
    val authorizationRetention: Duration = Duration.ofDays(1),
) {
    data class Registration(
        val perIp: Int = 60,
        val perIpWindow: Duration = Duration.ofHours(1),
        val total: Int = 1000,
        val totalWindow: Duration = Duration.ofDays(1),
    )
}
