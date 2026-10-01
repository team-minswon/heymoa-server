package com.heymoa.analysis.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration
import java.time.Instant

/**
 * [autoRequest] 는 화자 분리 완료·회의 종료 뒤 회의 분석을 스스로 요청할지입니다. 테스트 프로필만 끕니다.
 * [requestTimeout] 은 분석 요청 뒤 콜백을 기다리는 상한이고, 넘으면 흐름 상태가 분석 실패입니다. 큐 대기가 들어 있습니다.
 * [projectSummaryTimeout] 은 프로젝트 개념 요약이 같은 상한으로 시작하는 별도 키이고, 넘으면 읽을 때 실패로 보인다. 큐 대기가 들어 있다.
 */
@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
    val autoRequest: Boolean = true,
    val requestTimeout: Duration = Duration.ofMinutes(12),
    val projectSummaryTimeout: Duration = Duration.ofMinutes(12),
) {
    fun projectSummaryExpired(requestedAt: Instant, now: Instant): Boolean =
        requestedAt.plus(projectSummaryTimeout).isBefore(now)

    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)
}
