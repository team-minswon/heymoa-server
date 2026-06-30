package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.usage-cleanup")
data class AnalysisUsageCleanupProperties(val fixedDelay: Duration, val batchSize: Int)
