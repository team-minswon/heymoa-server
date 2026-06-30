package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.quota")
data class AnalysisQuotaProperties(
    val freeMonthlyLimit: Int,
    val reservationTtl: Duration,
)
