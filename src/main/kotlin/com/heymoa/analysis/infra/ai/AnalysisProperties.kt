package com.heymoa.analysis.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * [autoRequest] 는 화자 분리 완료·회의 종료 뒤 회의 분석을 스스로 요청할지입니다. 테스트 프로필만 끕니다.
 * [requestTimeout] 은 분석 요청 뒤 콜백을 기다리는 상한이고, 넘으면 흐름 상태가 분석 실패입니다. 큐 대기가 들어 있습니다.
 */
@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
    val autoRequest: Boolean = true,
    val requestTimeout: Duration = Duration.ofMinutes(12),
) {
    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)
}
