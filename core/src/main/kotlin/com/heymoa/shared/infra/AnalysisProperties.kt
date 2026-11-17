package com.heymoa.shared.infra

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

@ConfigurationProperties(prefix = "analysis")
data class AnalysisProperties(
    val ai: AiProperties,
    val autoRequest: Boolean = true,
    val autoRequestGrace: Duration = Duration.ofSeconds(15),
    val relationsRetryAttempts: Int = 2,
    val requestTimeout: Duration = Duration.ofMinutes(12),
    val runWatchdogFailureAlertAfter: Duration = Duration.ofMinutes(5),
    val priorNotes: Int = 0,
    val priorEvidenceLines: Int = 3,
    val meetingLinkNotes: Int = 30,
    val finalSummaryInputs: Boolean = false,
) {
    init {
        require(!autoRequestGrace.isNegative) { "autoRequestGrace 는 0 이상이어야 합니다." }
        require(relationsRetryAttempts >= 0) { "relationsRetryAttempts 는 0 이상이어야 합니다." }
        require(!runWatchdogFailureAlertAfter.isNegative && !runWatchdogFailureAlertAfter.isZero) {
            "runWatchdogFailureAlertAfter 는 0보다 커야 합니다."
        }
        require(priorNotes >= 0) { "priorNotes 는 0 이상이어야 합니다." }
        require(priorEvidenceLines >= 0) { "priorEvidenceLines 는 0 이상이어야 합니다." }
        require(meetingLinkNotes >= 0) { "meetingLinkNotes 는 0 이상이어야 합니다." }
    }

    data class AiProperties(val baseUrl: URI, val callbackBaseUrl: URI)
}
