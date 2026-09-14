package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import io.awspring.cloud.sqs.operations.SqsTemplate
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

@Component
class SqsMessageProducer(private val sqsTemplate: SqsTemplate, private val properties: SqsProperties) :
    MessageProducer {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(command: ProduceMessageCommand) {
        val queue = properties.queueName(command.destination)
        val message = command.message
        log.info("큐 발행 시작: queue={}, eventType={}, eventId={}", queue, message.eventType, message.eventId)
        val startedAt = System.currentTimeMillis()

        val result = sqsTemplate.send { to ->
            to.queue(queue).payload(message)
            if (queue.endsWith(FIFO_SUFFIX)) {
                // 헤더 이름으로 넣으면 일반 메시지 속성이 되고 템플릿이 임의 UUID 를 붙인다 --
                // 직렬화도 중복 제거도 안 된다
                to.messageDeduplicationId(message.eventId.toString())
                command.groupKey?.let { to.messageGroupId(it) }
            }
        }

        log.info(
            "큐 발행 완료: queue={}, eventId={}, messageId={}, elapsedMs={}",
            queue,
            message.eventId,
            result.messageId(),
            System.currentTimeMillis() - startedAt,
        )
    }

    private companion object {
        const val FIFO_SUFFIX = ".fifo"
    }
}
