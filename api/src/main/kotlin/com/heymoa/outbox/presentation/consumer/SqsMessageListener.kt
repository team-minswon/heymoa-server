package com.heymoa.outbox.presentation.consumer

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import io.awspring.cloud.sqs.annotation.SqsListener
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * 큐에서 봉투를 받아 [MessageConsumer] 에게 넘긴다. 폴링·동시성·삭제는 리스너 컨테이너가 든다.
 *
 * **처리 중 visibility 를 밀어 주지는 않는다** -- Standard 경로에는 그 장치가 없다. 소비자는
 * 큐의 visibility 안에 끝내야 한다.
 *
 * **플래그는 운영 탈출구다.** 리스너 컨테이너가 기동에서 `GetQueueUrl` 을 기다려, SQS 가 안 닿으면
 * 앱이 통째로 안 뜬다 ([com.heymoa.outbox.infra.sqs.SqsRoundTripIT]). 끄면 리스너만 떼고 띄운다.
 * 검사에서 꺼 두는 것은 그 곁가지다.
 */
@Component
@ConditionalOnProperty("aws.sqs.listener.enabled", havingValue = "true")
class SqsMessageListener(consumers: List<MessageConsumer>) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 겹치면 `associateBy` 가 조용히 하나를 버려 그 이벤트가 영영 안 처리된다. 기동에서 터뜨린다. */
    private val byKey: Map<Pair<String, String>, MessageConsumer> = consumers
        .groupBy { it.destination to it.eventType }
        .mapValues { (key, found) ->
            require(found.size == 1) { "소비자가 겹칩니다: $key" }
            found.single()
        }

    // 큐를 더 받으려면 메서드를 더한다 -- `@SqsListener` 가 컴파일 시점 애너테이션이라
    // 설정을 돌며 만들 수가 없다.
    // 소비자가 행 잠금과 Hikari 커넥션을 SES 왕복 내내 쥔다. 기본 10 = 풀 10 이라 이 큐 하나가
    // DB 를 통째로 비울 수 있다.
    //
    // **둘을 같이 줄인다.** `maxMessagesPerPoll` 기본값이 10 이라 동시성만 낮추면
    // spring-cloud-aws 가 기동에서 `IllegalArgumentException` 을 던진다 (APP-670 에서 운영 배포가
    // 이것으로 롤백됐다). 검사는 값이 아니라 두 값의 관계를 본다.
    @SqsListener("\${aws.sqs.queues.outbound}", maxConcurrentMessages = "2", maxMessagesPerPoll = "2")
    fun outbound(message: OutboxMessage) = dispatch(Destination.OUTBOUND, message)

    // 리스너 스레드는 재사용된다. 대상 식별자를 실은 봉투면 처리 동안만 MDC 에 싣는다(APP-1362)
    private fun dispatch(destination: String, message: OutboxMessage) = withLogContext(
        LogContext.NOTE_ID to message.payload[LogContext.NOTE_ID] as? String,
        LogContext.WORKSPACE_ID to message.payload[LogContext.WORKSPACE_ID] as? String,
    ) {
        val consumer = byKey[destination to message.eventType]
            // 삼키면 조용히 지워진다. 던져야 재배달되고 끝내 DLQ 로 간다
            ?: throw UnknownEventTypeException("$destination 에 소비자가 없습니다: ${message.eventType}")

        consumer.consume(message)
        log.info(
            "큐 메시지 처리 완료: destination={}, eventType={}, eventId={}",
            destination,
            message.eventType,
            message.eventId,
        )
    }
}
