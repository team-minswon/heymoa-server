package com.heymoa.billing.infra.redis

import com.heymoa.billing.application.BillingAlarmMemoryPort
import com.heymoa.billing.application.BillingWatchCounts
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class ValkeyBillingAlarmMemory(private val redis: StringRedisTemplate) : BillingAlarmMemoryPort {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun rememberIfDue(counts: BillingWatchCounts, repeatEvery: Duration): Boolean = try {
        val value = counts.toString()
        redis.opsForValue().get(KEY) != value && redis.opsForValue().setGet(KEY, value, repeatEvery) != value
    } catch (e: DataAccessException) {
        log.warn("결제 이상 알림 기억 실패: reason={}", e.javaClass.simpleName)
        ALARM_WHEN_UNKNOWN
    }

    override fun forget() {
        try {
            redis.delete(KEY)
        } catch (e: DataAccessException) {
            log.warn("결제 이상 알림 기억 지우기 실패: reason={}", e.javaClass.simpleName)
        }
    }

    private companion object {
        const val ALARM_WHEN_UNKNOWN = true
        const val KEY = "heymoa:billing:watch:alarmed"
    }
}
