package com.heymoa.analysis.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
) {
    data class AiProperties(
        val baseUrl: URI,
        val callbackBaseUrl: URI,
    )
}
