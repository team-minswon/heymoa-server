package com.heymoa.outbox.infra.sqs

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("aws.sqs")
data class SqsProperties(val queues: Map<String, String> = emptyMap(), val send: Send = Send()) {
    fun queueName(destination: String) = requireNotNull(queues[destination]) { "설정에 없는 큐입니다: $destination" }

    /**
     * @param callTimeout SDK 재시도까지 합친 호출 전체
     * @param attemptTimeout HTTP 시도 하나. 넘기면 SDK 가 다시 시도하고, 전체가 [callTimeout] 에서 끊깁니다
     */
    data class Send(
        val callTimeout: Duration = Duration.ofSeconds(5),
        val attemptTimeout: Duration = Duration.ofSeconds(2),
    )
}
