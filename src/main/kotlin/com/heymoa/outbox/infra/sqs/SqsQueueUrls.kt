package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.UnknownDestinationException
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Lazy
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sqs.SqsClient
import java.util.concurrent.ConcurrentHashMap

/**
 * 논리 이름 → 큐 URL.
 *
 * **기동 때 해석하지 않는다.** 그러면 AWS 가 안 되는 순간 앱이 못 뜨고, 큐와 무관한 기능까지
 * 같이 죽는다. 처음 쓸 때 해석하고 **성공한 것만 캐시한다** -- 실패는 캐시하지 않아서 권한이
 * 복구되면 앱을 다시 안 띄워도 살아난다.
 *
 * 이름으로 URL 을 얻으려면 `sqs:GetQueueUrl` 이 필요하다. 그 권한이 없으면 여기서 터진다.
 */
@Component
class SqsQueueUrls(@param:Lazy private val client: SqsClient, private val properties: SqsProperties) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val cache = ConcurrentHashMap<String, String>()

    /** 설정에 이름이 있는 논리 큐들. 없는 것은 「이 환경에서는 안 쓴다」는 뜻이다. */
    fun configured(): Set<String> = properties.queues.keys

    fun urlOf(destination: String): String = cache.getOrPut(destination) {
        val name = properties.queues[destination]
            ?: throw UnknownDestinationException("설정에 없는 큐입니다: $destination")
        client.getQueueUrl { it.queueName(name) }.queueUrl()
            .also { log.info("SQS 큐 URL 해석: destination={}, queue={}", destination, name) }
    }
}
