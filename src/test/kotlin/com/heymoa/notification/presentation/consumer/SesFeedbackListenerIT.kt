package com.heymoa.notification.presentation.consumer

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.support.log.LogCapture
import com.heymoa.support.sqs.MiniStackContainer
import io.awspring.cloud.sqs.config.SqsMessageListenerContainerFactory
import io.awspring.cloud.sqs.listener.MessageListener
import io.awspring.cloud.sqs.listener.acknowledgement.Acknowledgement
import io.awspring.cloud.sqs.listener.acknowledgement.handler.AcknowledgementMode
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Duration

class SesFeedbackListenerIT {
    @Test
    fun `원문 문자열을 직접 파싱하고 실패는 삭제 없이 DLQ로 보낸다`() {
        MiniStackContainer.client().use { client ->
            val queue = "ses-feedback-invalid"
            val url = MiniStackContainer.createQueue(client, queue)
            val listener = SesFeedbackListener(jacksonObjectMapper())
            val container = SqsMessageListenerContainerFactory.builder<String>()
                .sqsAsyncClient(client)
                .configure { it.acknowledgementMode(AcknowledgementMode.MANUAL) }
                .messageListener(
                    MessageListener { message ->
                        listener.receive(
                            message.payload,
                            object : Acknowledgement {
                                override fun acknowledge() = Acknowledgement.acknowledge(message)
                                override fun acknowledgeAsync() = Acknowledgement.acknowledgeAsync(message)
                            },
                        )
                    },
                ).build().createContainer(queue)

            LogCapture(SesFeedbackListener::class).use { capture ->
                val logger = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
                val allLogs = ListAppender<ILoggingEvent>().apply { start() }
                logger.addAppender(allLogs)
                container.start()
                try {
                    val valid = """
                        {"source":"aws.ses","detail-type":"Email Sent","detail":{"mail":{
                          "messageId":"010c01a19eebd559-09ed89c9-9c88-404f-9e9a-c72045f7e37d-000000",
                          "destination":["private-person@example.com"]}}}
                    """.trimIndent()
                    client.sendMessage { it.queueUrl(url).messageBody(valid) }.get()
                    await().atMost(Duration.ofSeconds(30)).untilAsserted {
                        assertThat(capture.lines("SES 전달 이벤트 수신")).hasSize(1)
                    }
                    // JSON으로 변환되기 전의 문자열이어야 Jackson 예외가 프레임워크 밖으로 새지 않습니다.
                    client.sendMessage {
                        it.queueUrl(url).messageBody("{private-person@example.com private-body")
                    }.get()
                    await().atMost(Duration.ofSeconds(30)).untilAsserted {
                        val count = client.getQueueAttributes {
                            it.queueUrl("$url-dlq").attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)
                        }.get().attributes()[QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES]!!.toInt()
                        assertThat(count).isEqualTo(1)
                    }
                    assertThat(capture.lines("SES 전달 이벤트 처리 실패")).hasSizeGreaterThanOrEqualTo(2)
                        .allMatch { it == "SES 전달 이벤트 처리 실패: reason=INVALID_EVENT_OR_ACK_FAILURE" }
                    assertThat(capture.lines("SES 전달 이벤트 수신")).hasSize(1)
                    assertThat(
                        allLogs.list.map {
                            it.formattedMessage + (it.throwableProxy?.message ?: "")
                        }.joinToString(),
                    )
                        .doesNotContain("private-person@example.com", "private-body")
                } finally {
                    container.stop()
                    logger.detachAppender(allLogs)
                    allLogs.stop()
                }
            }
        }
    }
}
