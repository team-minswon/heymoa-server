package com.realillust.analysis.application

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties(prefix = "analysis.job")
data class AnalysisJobProperties(
    val fixedDelay: Duration,
    val staleTimeout: Duration,
    val batchSize: Int,
    val maxAttempts: Int,
    val retryBackoffs: List<Duration>,
) {
    init {
        require(maxAttempts > 0) { "analysis.job.max-attempts must be positive." }
        require(retryBackoffs.isNotEmpty()) { "analysis.job.retry-backoffs must not be empty." }
    }

    fun backoffForAttempt(attempts: Int): Duration {
        val index = (attempts - 1).coerceAtLeast(0).coerceAtMost(retryBackoffs.lastIndex)
        return retryBackoffs[index]
    }
}
