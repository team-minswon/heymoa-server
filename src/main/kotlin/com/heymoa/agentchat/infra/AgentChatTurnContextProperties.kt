package com.heymoa.agentchat.infra

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 시작·재개 요청에 `noteStates`·`requestedAt`을 실을지. ai 요청 스키마가 모르는 필드를 거절하므로 ai 가 두 필드를 받는 버전으로
 * 배포된 뒤에만 켠다. 저장은 이 값과 무관하게 한다.
 */
@ConfigurationProperties("agent-chat.turn-context")
data class AgentChatTurnContextProperties(val enabled: Boolean = false)
