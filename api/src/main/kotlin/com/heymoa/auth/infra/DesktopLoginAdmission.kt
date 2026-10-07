package com.heymoa.auth.infra

import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.application.exception.DesktopLoginAdmissionUnavailableException
import com.heymoa.auth.application.exception.DesktopLoginRateLimitedException
import com.heymoa.shared.infra.DesktopAuthProperties
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.DefaultRedisScript
import org.springframework.stereotype.Component

@Component
class DesktopLoginAdmission(
    private val redis: StringRedisTemplate,
    private val properties: DesktopAuthProperties,
    private val registry: MeterRegistry,
) {
    fun admit(ip: String) {
        val retryMillis = try {
            redis.execute(
                SCRIPT,
                listOf("heymoa:{desktop-login}:global", "heymoa:{desktop-login}:ip:${DesktopAuthHandler.hash(ip)}"),
                properties.admissionWindow.toMillis().toString(),
                properties.admissionGlobal.toString(),
                properties.admissionPerIp.toString(),
            ) ?: throw IllegalStateException("Valkey admission 응답이 없습니다.")
        } catch (e: DataAccessException) {
            registry.counter("heymoa.desktop.login.admission", "result", "unavailable").increment()
            throw DesktopLoginAdmissionUnavailableException(e)
        }
        if (retryMillis > 0) {
            registry.counter("heymoa.desktop.login.admission", "result", "rejected").increment()
            throw DesktopLoginRateLimitedException(
                ((retryMillis + 999) / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            )
        }
        registry.counter("heymoa.desktop.login.admission", "result", "accepted").increment()
    }

    companion object {
        private val SCRIPT = DefaultRedisScript(
            """
            local retry = 0
            for i = 1, 2 do
                if tonumber(redis.call('GET', KEYS[i]) or '0') >= tonumber(ARGV[i + 1]) then
                    retry = math.max(retry, redis.call('PTTL', KEYS[i]), 1)
                end
            end
            if retry > 0 then return retry end
            for i = 1, 2 do
                if redis.call('INCR', KEYS[i]) == 1 then redis.call('PEXPIRE', KEYS[i], ARGV[1]) end
            end
            return 0
            """.trimIndent(),
            Long::class.java,
        )
    }
}
