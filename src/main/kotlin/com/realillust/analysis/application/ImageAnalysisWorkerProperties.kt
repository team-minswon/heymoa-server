package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.image-analysis-worker")
data class ImageAnalysisWorkerProperties(val baseUrl: String, val connectTimeout: Duration, val readTimeout: Duration)
