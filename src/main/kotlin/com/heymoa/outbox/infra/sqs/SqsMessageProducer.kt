package com.heymoa.outbox.infra.sqs

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.outbox.application.MessageProducer
import com.heymoa.outbox.application.ProduceMessageCommand
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Lazy
import org.springframework.stereotype.Component
import software.amazon.awssdk.services.sqs.SqsClient

/**
 * [MessageProducer] 의 SQS 구현.
 *
 * **`MessageGroupId` 와 `MessageDeduplicationId` 를 여기서 만들지 않는다** -- 둘 다 아웃박스 행에서
 * 온다(`group_key` 와 `id`). 여기서 payload 를 파서 만들면 「식별자만 싣는다」는 전제가 깨지고
 * 이 구현이 각 도메인 payload 모양을 알게 된다.
 *
 * 지금 큐는 전부 Standard 라 그 둘을 **실어도 무시된다.** 그래도 실어 둔다 -- 어떤 큐가 FIFO 가
 * 되는 날 이 코드가 안 바뀐다.
 */
@Component
class SqsMessageProducer(
    @param:Lazy private val client: SqsClient,
    private val queueUrls: SqsQueueUrls,
    private val objectMapper: ObjectMapper,
) : MessageProducer {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(command: ProduceMessageCommand) {
        val url = queueUrls.urlOf(command.destination)
        val body = objectMapper.writeValueAsString(command.message)

        client.sendMessage { request ->
            request.queueUrl(url).messageBody(body)
            // FIFO 전용 필드다. Standard 큐에 넣으면 거부하므로 큐 이름으로 가른다
            if (url.endsWith(FIFO_SUFFIX)) {
                request.messageDeduplicationId(command.message.eventId.toString())
                command.groupKey?.let(request::messageGroupId)
            }
        }

        // **본문을 안 남긴다.** 식별자만 싣더라도 그 식별자가 무엇에 대한 것인지는 행이 안다
        log.info(
            "큐로 보냄: destination={}, eventType={}, eventId={}",
            command.destination,
            command.message.eventType,
            command.message.eventId,
        )
    }

    companion object {
        private const val FIFO_SUFFIX = ".fifo"
    }
}
