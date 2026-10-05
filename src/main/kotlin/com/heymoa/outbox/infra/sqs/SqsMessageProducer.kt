package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.outbox.application.exception.OutboxSendTimeoutException
import io.awspring.cloud.sqs.operations.SqsTemplate
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException
import software.amazon.awssdk.core.exception.ApiCallTimeoutException

@Component
class SqsMessageProducer(private val sqsTemplate: SqsTemplate, private val properties: SqsProperties) :
    MessageProducer {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(command: ProduceMessageCommand) {
        val queue = properties.queueName(command.destination)
        val message = command.message
        val startedAt = System.currentTimeMillis()

        val result = try {
            sqsTemplate.send<OutboxMessage> { to ->
                to.queue(queue).payload(message)
                if (queue.endsWith(FIFO_SUFFIX)) {
                    // 헤더 이름으로 넣으면 일반 메시지 속성이 되고 템플릿이 임의 UUID 를 붙인다 --
                    // 직렬화도 중복 제거도 안 된다
                    to.messageDeduplicationId(message.eventId.toString())
                    command.groupKey?.let { to.messageGroupId(it) }
                }
            }
        } catch (e: Exception) {
            // 템플릿이 SDK 예외를 자기 예외로 감싸 던진다. 시한([SqsSendTimeoutConfig])은 원인 사슬에 있다
            if (generateSequence<Throwable>(e) { it.cause }.any { it.isTimeout() }) {
                throw OutboxSendTimeoutException("큐 발행 시한 초과: queue=$queue", e)
            }
            throw e
        }

        log.info(
            "큐 발행 완료: queue={}, eventType={}, eventId={}, messageId={}, elapsedMs={}",
            queue,
            message.eventType,
            message.eventId,
            result.messageId(),
            System.currentTimeMillis() - startedAt,
        )
    }

    private fun Throwable.isTimeout() = this is ApiCallTimeoutException || this is ApiCallAttemptTimeoutException

    private companion object {
        const val FIFO_SUFFIX = ".fifo"
    }
}
