package com.heymoa.outbox.infra.sqs

import org.springframework.boot.context.properties.ConfigurationProperties

/** 논리 큐 이름 → 실제 큐 이름. 리전·자격 증명은 `spring.cloud.aws.*` 가 가진다. */
@ConfigurationProperties("aws.sqs")
data class SqsProperties(val queues: Map<String, String> = emptyMap()) {
    fun queueName(destination: String) = requireNotNull(queues[destination]) { "설정에 없는 큐입니다: $destination" }
}
