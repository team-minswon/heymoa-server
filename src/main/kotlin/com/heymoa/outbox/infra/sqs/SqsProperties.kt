package com.heymoa.outbox.infra.sqs

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * 논리 큐 이름 → 실제 큐 이름. **매핑을 설정이 소유한다** -- 환경이 갈리는 날 코드가 아니라
 * 여기가 갈린다.
 *
 * 리전·자격 증명·엔드포인트는 여기 없다. `spring.cloud.aws.*` 가 가지고, 기본 체인에 맡긴다.
 */
@ConfigurationProperties("aws.sqs")
data class SqsProperties(val queues: Map<String, String> = emptyMap()) {
    fun queueName(destination: String): String = queues[destination]
        ?: throw IllegalArgumentException("설정에 없는 큐입니다: $destination")
}
