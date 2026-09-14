package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import io.awspring.cloud.sqs.operations.SqsTemplate
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/**
 * 봉투를 큐로 보낸다. 직렬화·재시도·타임아웃은 `SqsTemplate` 이 든다.
 *
 * **`MessageGroupId` 는 큐 이름이 `.fifo` 일 때만 싣는다.** Standard 큐에 넣으면 SQS 가
 * 거부한다. 값은 아웃박스 행에서 오므로 어떤 큐가 FIFO 가 되는 날 이 코드는 안 바뀐다.
 */
@Component
class SqsMessageProducer(private val sqsTemplate: SqsTemplate, private val properties: SqsProperties) :
    MessageProducer {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(command: ProduceMessageCommand) {
        val queue = properties.queueName(command.destination)
        val message = command.message

        sqsTemplate.send { to ->
            to.queue(queue).payload(message)
            if (queue.endsWith(FIFO_SUFFIX)) {
                // 같은 행을 두 번 보내도 5분 창 안이면 SQS 가 거른다
                to.header(DEDUPLICATION_ID, message.eventId.toString())
                command.groupKey?.let { to.header(GROUP_ID, it) }
            }
        }

        // 본문은 안 남긴다 -- 식별자만 실려 있어도 payload 는 도메인의 것이다
        log.info("큐로 보냈습니다: queue={}, eventType={}, eventId={}", queue, message.eventType, message.eventId)
    }

    companion object {
        private const val FIFO_SUFFIX = ".fifo"
        private const val DEDUPLICATION_ID = "message-deduplication-id"
        private const val GROUP_ID = "message-group-id"
    }
}
