package com.heymoa.analysis.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

/** [autoRequest] 는 화자 분리 완료·회의 종료 뒤 회의 분석을 스스로 요청할지입니다. 테스트 프로필만 끕니다. */
@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(val ai: AiProperties, val autoRequest: Boolean = true) {
    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)
}
