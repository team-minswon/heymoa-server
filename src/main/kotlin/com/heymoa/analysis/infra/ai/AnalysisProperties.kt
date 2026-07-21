package com.heymoa.analysis.infra.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(val ai: AiProperties, val watchdog: WatchdogProperties = WatchdogProperties()) {
    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)

    data class WatchdogProperties(
        val timeout: Duration = Duration.ofMinutes(10),
        val interval: Duration = Duration.ofMinutes(1),
        val enabled: Boolean = true,
        // 한 sweep이 처리할 최대 잡 수. 대량 backlog에서 한 sweep이 무한정 길어지지 않게 제한한다.
        val batchSize: Int = 100,
    )
}
