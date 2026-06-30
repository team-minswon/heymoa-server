package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.rate-limit")
data class AnalysisRateLimitProperties(
    val perSecondLimit: Int,
    val tenMinuteLimit: Int,
    val cacheTtl: Duration,
    val maximumSize: Long,
)
