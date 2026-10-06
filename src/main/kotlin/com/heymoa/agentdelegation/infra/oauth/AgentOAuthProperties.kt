package com.heymoa.agentdelegation.infra.oauth

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 외부 에이전트 OAuth 인가 서버(APP-885). **꺼져 있으면 인가 서버 체인·저장소·정리 스케줄러가 등록되지 않아** `/mcp` 와
 * 나머지 경로가 지금과 같다. 운영은 동의 화면·토큰 발급·갱신(APP-886·887·888)이 나간 뒤 켠다 — 먼저 켜면 개인 토큰이
 * 만료된 Claude Code 가 401 안내를 보고 아직 없는 동의 화면으로 사용자를 데려간다.
 */
@ConfigurationProperties(prefix = "agent-oauth")
data class AgentOAuthProperties(
    val enabled: Boolean = false,
    /**
     * 돌아갈 주소로 받을 https 호스트. loopback(`127.0.0.1`·`localhost`·`[::1]`)의 http 는 이 목록과 상관없이 받는다.
     * 아무 https 나 받으면 공격자가 자기 사이트를 등록하고 피해자의 「허락」 한 번으로 토큰을 가져간다.
     * `claude.com` 은 claude.ai 콜백이 옮겨 갈 자리다 — Anthropic 이 둘 다 허용하라고 안내한다(APP-932).
     */
    val allowedRedirectHosts: Set<String> = setOf("claude.ai", "claude.com", "chatgpt.com"),
    val registration: Registration = Registration(),
    /** 등록한 지 이만큼 지났는데 인가 기록도 OAuth 연결도 없는 클라이언트는 지운다. 클라이언트는 다시 등록하면 된다. */
    val unusedClientTtl: Duration = Duration.ofHours(24),
    /** 쓰지 않은 등록과 지난 등록 시도를 지우는 간격. */
    val cleanupInterval: Duration = Duration.ofHours(1),
    /**
     * access 토큰 수명(APP-886). 회수는 수명과 상관없이 다음 요청부터 막히므로(위임 판정), 이 값은 아무도 모르게 샌 토큰이
     * 얼마나 사는지의 상한이다.
     */
    val accessTokenTtl: Duration = Duration.ofHours(1),
    /**
     * refresh 토큰 수명(APP-887). 갱신할 때마다 새로 나오므로 「얼마나 안 쓰면 다시 허락하나」다. 위임의 유휴 만료(90일)와
     * 같게 두어 규칙을 하나로 둔다.
     */
    val refreshTokenTtl: Duration = Duration.ofDays(90),
    /**
     * 바뀐 refresh 가 이 안에 다시 오면 재시도·동시 요청으로 보고 회수하지 않는다(APP-887). 그 안에서도 토큰은 더 나가지
     * 않는다. 길수록 공격자 바로 뒤의 정상 갱신을 놓칠 확률이 커진다(1시간 갱신 주기에서 10초는 약 0.3%).
     */
    val refreshReuseGrace: Duration = Duration.ofSeconds(10),
    /** 동의 전에 멈춘 인가 기록과 토큰이 모두 끝난 인가 기록을 이만큼 두고 지운다(APP-886). */
    val authorizationRetention: Duration = Duration.ofDays(1),
) {
    /**
     * 자체 등록 상한. claude.ai·ChatGPT 는 자기 서버 IP 로 등록해 사용자들이 IP 를 공유하므로 IP 상한을 넉넉히 두고, 한 곳이
     * 예산을 다 쓰지 못하게 전체 상한을 따로 둔다.
     */
    data class Registration(
        val perIp: Int = 60,
        val perIpWindow: Duration = Duration.ofHours(1),
        val total: Int = 1000,
        val totalWindow: Duration = Duration.ofDays(1),
    )
}
