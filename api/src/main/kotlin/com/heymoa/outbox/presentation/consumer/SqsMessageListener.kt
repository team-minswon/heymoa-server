package com.heymoa.outbox.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.withLogContext
import io.awspring.cloud.sqs.annotation.SqsListener
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionException
import software.amazon.awssdk.core.exception.SdkException

/** Standard 경로에는 처리 중 visibility 연장이 없어 소비자가 큐의 visibility 안에 끝내야 합니다. 리스너 컨테이너는 기동에서 `GetQueueUrl` 을 기다립니다. */
@Component
@ConditionalOnProperty("aws.sqs.listener.enabled", havingValue = "true")
class SqsMessageListener(consumers: List<MessageConsumer>) {
    private val log = LoggerFactory.getLogger(javaClass)

    private val byKey: Map<Pair<String, String>, MessageConsumer> = consumers
        .groupBy { it.destination to it.eventType }
        .mapValues { (key, found) ->
            require(found.size == 1) { "소비자가 겹칩니다: $key" }
            found.single()
        }

    // `@SqsListener` 가 컴파일 시점 애너테이션이라 큐를 더 받으려면 메서드를 더합니다.
    // 동시성과 `maxMessagesPerPoll`(기본 10)을 같이 줄입니다. 동시성만 낮추면 spring-cloud-aws 가 기동에서 IllegalArgumentException 을 던집니다.
    @SqsListener("\${aws.sqs.queues.outbound}", maxConcurrentMessages = "2", maxMessagesPerPoll = "2")
    fun outbound(message: OutboxMessage) = dispatch(Destination.OUTBOUND, message)

    private fun dispatch(destination: String, message: OutboxMessage) = withLogContext(
        LogContext.NOTE_ID to message.payload[LogContext.NOTE_ID] as? String,
        LogContext.WORKSPACE_ID to message.payload[LogContext.WORKSPACE_ID] as? String,
    ) {
        try {
            val consumer = byKey[destination to message.eventType]
                // 삼키면 조용히 지워집니다. 던져야 재배달되고 끝내 DLQ 로 갑니다
                ?: throw UnknownEventTypeException("$destination 에 소비자가 없습니다: ${message.eventType}")
            consumer.consume(message)
        } catch (e: Exception) {
            logFailure(destination, message, e)
            throw e
        }
        log.info(
            "큐 메시지 처리 완료: destination={}, eventType={}, eventId={}",
            destination,
            message.eventType,
            message.eventId,
        )
    }

    private fun logFailure(destination: String, message: OutboxMessage, e: Exception) {
        when (e) {
            is EmailRejectedException -> Unit

            is SdkException, is DataAccessException, is TransactionException -> log.warn(
                "큐 메시지 처리 실패: destination={}, eventType={}, eventId={}, exception={}",
                destination,
                message.eventType,
                message.eventId,
                e.javaClass.simpleName,
            )

            else -> log.error(
                "큐 메시지 처리 실패: destination={}, eventType={}, eventId={}",
                destination,
                message.eventType,
                message.eventId,
                e,
            )
        }
    }
}
