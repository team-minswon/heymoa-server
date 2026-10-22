package com.heymoa.eventstream.infra.valkey

import com.heymoa.shared.application.UserEventHintPort
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.USER_EVENT_HINT_EXECUTOR
import com.heymoa.shared.infra.UserEventStreamMetrics
import com.heymoa.shared.infra.UserEventStreamProperties
import io.lettuce.core.RedisCommandTimeoutException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.dao.QueryTimeoutException
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionHandler

/**
 * 힌트를 Valkey 로 보낸다 (APP-1331). 노트 토픽 릴레이와 달리 **부르는 스레드가 Valkey 를 기다리지 않는다** — 힌트는 발행
 * 지점이 많고 커밋 콜백에서 오는데, 그 콜백 동안 JDBC 커넥션이 풀에 돌아가지 않는다(10-04 점검의 「Valkey 동기 발행」).
 * 전용 실행기(스레드 하나·유한 큐)에 넣기만 하고, 가득 차면 버리고 센다. 실패도 세고 버린다 — 힌트는 유실을 허용한다.
 *
 * 꺼져 있으면 아무것도 넣지 않는다(기본값).
 */
@Component
class ValkeyUserEventHintPublisher(
    private val redis: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val properties: UserEventStreamProperties,
    private val metrics: UserEventStreamMetrics,
    @Qualifier(USER_EVENT_HINT_EXECUTOR) private val executor: Executor,
) : UserEventHintPort {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 실행기 스레드 하나만 읽고 쓴다. 같은 실패가 이어지면 첫 줄만 남긴다. */
    private var failing = false

    override fun publish(hint: UserEventHint) {
        if (!properties.enabled) return
        executor.execute { send(hint) }
    }

    private fun send(hint: UserEventHint) {
        try {
            val body = objectMapper.writeValueAsString(mapOf("name" to hint.name, "data" to hint.data))
            redis.convertAndSend(UserEventHint.channel(hint.scope), body)
            metrics.published(hint.name)
            if (failing) log.info("힌트 발행 복구 완료: kind={}", hint.name)
            failing = false
        } catch (e: Exception) {
            metrics.publishFailed(classify(e))
            if (!failing) log.warn("힌트 발행 실패: kind={}, exception={}", hint.name, e.javaClass.simpleName)
            failing = true
        }
    }

    private fun classify(cause: Throwable): String {
        val chain = generateSequence(cause) { it.cause?.takeIf { next -> next !== it } }.take(CAUSE_DEPTH).toList()
        return when {
            chain.any { it is QueryTimeoutException || it is RedisCommandTimeoutException } -> "timeout"
            chain.any { it is RedisConnectionFailureException } -> "connection"
            else -> "other"
        }
    }

    private companion object {
        const val CAUSE_DEPTH = 8
    }
}

@Configuration
class UserEventHintExecutorConfig {
    /**
     * 스레드 하나면 충분하다 — 힌트는 사람 행동 단위다. 거절(가득 참·종료 중)은 예외를 던지지 않고 세기만 한다. 커밋 콜백에서
     * 던지면 이미 커밋된 요청이 오류로 끝난다. 종료 때 남은 힌트는 버린다 — 재연결이 전체를 다시 읽는다.
     */
    @Bean(USER_EVENT_HINT_EXECUTOR)
    fun userEventHintExecutor(
        properties: UserEventStreamProperties,
        metrics: UserEventStreamMetrics,
    ): ThreadPoolTaskExecutor = ThreadPoolTaskExecutor().apply {
        corePoolSize = 1
        maxPoolSize = 1
        queueCapacity = properties.publishQueueCapacity
        setThreadNamePrefix("user-event-hint-")
        setRejectedExecutionHandler(
            RejectedExecutionHandler { _, _ -> metrics.dropped(UserEventStreamMetrics.DROP_QUEUE_FULL) },
        )
        setWaitForTasksToCompleteOnShutdown(false)
    }
}
