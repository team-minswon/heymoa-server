package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import io.awspring.cloud.sqs.annotation.SqsListener
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * 큐에서 봉투를 받아 [MessageConsumer] 에게 넘긴다. 폴링·동시성·visibility 연장·삭제는
 * Spring Cloud AWS 의 리스너 컨테이너가 든다.
 *
 * **큐마다 메서드 하나다.** 한 큐에 이벤트 종류가 섞이지만 SQS 는 종류로 배정해 주지 않으므로
 * 받은 뒤에 [MessageConsumer.eventType] 으로 고른다.
 *
 * **던지면 안 지운다.** 컨테이너가 ack 를 안 하고, visibility 가 지나면 다시 배달되며,
 * `maxReceiveCount` 를 넘기면 DLQ 로 간다.
 */
@Component
@ConditionalOnProperty("aws.sqs.listener.enabled", havingValue = "true", matchIfMissing = true)
class SqsMessageListener(consumers: List<MessageConsumer>) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 논리 큐 → (이벤트 종류 → 소비자). 같은 자리에 둘이면 조용히 하나가 버려지므로 기동에서 터뜨린다. */
    private val byDestination: Map<String, Map<String, MessageConsumer>> = consumers
        .groupBy { it.destination }
        .mapValues { (destination, list) ->
            val duplicated = list.groupBy { it.eventType }.filterValues { it.size > 1 }
            require(duplicated.isEmpty()) { "큐 $destination 의 소비자 eventType 이 겹칩니다: ${duplicated.keys}" }
            list.associateBy { it.eventType }
        }

    @SqsListener("\${aws.sqs.queues.outbound}")
    fun outbound(message: OutboxMessage) = dispatch(OUTBOUND, message)

    @SqsListener("\${aws.sqs.queues.media}")
    fun media(message: OutboxMessage) = dispatch(MEDIA, message)

    private fun dispatch(destination: String, message: OutboxMessage) {
        val consumer = byDestination[destination]?.get(message.eventType)
            ?: throw UnknownEventTypeException(
                "큐 $destination 에 소비자가 없는 이벤트 종류입니다: ${message.eventType}",
            )

        consumer.consume(message)
        log.info(
            "큐 메시지를 처리했습니다: destination={}, eventType={}, eventId={}",
            destination,
            message.eventType,
            message.eventId,
        )
    }

    companion object {
        const val OUTBOUND = "outbound"
        const val MEDIA = "media"
    }
}
