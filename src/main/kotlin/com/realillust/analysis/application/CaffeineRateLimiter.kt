package com.realillust.analysis.application

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.exception.RateLimitExceededException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

data class RateLimitBucketKey(val organizationId: Long, val window: String, val bucket: Long)

@Component
class CaffeineRateLimiter(properties: AnalysisRateLimitProperties, private val clock: Clock) : AnalysisRateLimiter {
    private val cache: Cache<RateLimitBucketKey, AtomicInteger> = Caffeine.newBuilder()
        .expireAfterWrite(properties.cacheTtl)
        .maximumSize(properties.maximumSize)
        .build()

    private val perSecondLimit = properties.perSecondLimit
    private val tenMinuteLimit = properties.tenMinuteLimit

    override fun check(context: AnalysisAdmissionContext) {
        val epochSecond = Instant.now(clock).epochSecond
        checkWindow(context.organizationId, "1s", epochSecond, perSecondLimit)
        checkWindow(context.organizationId, "10m", epochSecond / TEN_MINUTE_SECONDS, tenMinuteLimit)
    }

    private fun checkWindow(organizationId: Long, window: String, bucket: Long, limit: Int) {
        val key = RateLimitBucketKey(organizationId, window, bucket)
        val count = cache.get(key) { AtomicInteger(0) }.incrementAndGet()
        if (count > limit) {
            throw RateLimitExceededException()
        }
    }

    companion object {
        private const val TEN_MINUTE_SECONDS = 600
    }
}
