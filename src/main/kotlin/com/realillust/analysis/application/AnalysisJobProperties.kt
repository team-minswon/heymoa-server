package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.job")
data class AnalysisJobProperties(val fixedDelay: Duration, val staleTimeout: Duration, val batchSize: Int)
