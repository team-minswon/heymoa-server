package com.heymoa.outbox.infra.sqs

import com.heymoa.outbox.application.Destination
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.support.sqs.MiniStackContainer
import io.awspring.cloud.sqs.QueueAttributesResolvingException
import io.awspring.cloud.sqs.config.SqsMessageListenerContainerFactory
import io.awspring.cloud.sqs.listener.MessageListener
import io.awspring.cloud.sqs.listener.QueueNotFoundStrategy
import io.awspring.cloud.sqs.listener.SqsMessageListenerContainer
import io.awspring.cloud.sqs.operations.SqsTemplate
import io.awspring.cloud.sqs.support.converter.SqsMessagingMessageConverter
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider
import software.amazon.awssdk.regions.Region
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import tools.jackson.module.kotlin.jacksonMapperBuilder
import java.net.URI
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SqsRoundTripIT {
    private val client: SqsAsyncClient = MiniStackContainer.client()
    private val template: SqsTemplate = SqsTemplate.newTemplate(client)
    private val containers = mutableListOf<SqsMessageListenerContainer<OutboxMessage>>()

    @AfterAll
    fun tearDown() {
        containers.forEach { it.stop() }
        client.close()
    }

    @Test
    fun `보낸 봉투가 그대로 와서 지워진다`() {
        val queue = "round-trip"
        val url = MiniStackContainer.createQueue(client, queue)
        val seen = ConcurrentLinkedQueue<OutboxMessage>()
        listen(queue) { seen += it }

        send(queue, message(eventId = 11))

        await().atMost(TIMEOUT).untilAsserted {
            assertThat(seen).hasSize(1)
            assertThat(seen.first()).isEqualTo(message(eventId = 11))
        }

        // 큐 깊이 0 으로는 못 봅니다. 안 지워도 visibility 동안 0 이라 만료를 지나 다시 안 오는 것까지 봐야 삭제입니다
        await().pollDelay(AFTER_VISIBILITY).atMost(TIMEOUT).untilAsserted {
            assertThat(seen).hasSize(1)
            assertThat(visible(url)).isZero()
            assertThat(visible(dlqUrl(url))).isZero()
        }
    }

    @Test
    fun `소비가 실패하면 안 지우고 다시 배달된다`() {
        val queue = "redeliver"
        MiniStackContainer.createQueue(client, queue)
        val failNext = AtomicBoolean(true)
        val seen = ConcurrentLinkedQueue<OutboxMessage>()
        listen(queue) {
            val shouldFail = failNext.getAndSet(false)
            seen += it
            if (shouldFail) throw IllegalStateException("일부러 실패")
        }

        send(queue, message(eventId = 22))

        await().atMost(TIMEOUT).untilAsserted { assertThat(seen).hasSize(2) }
    }

    /** 리스너 컨테이너는 기동에서 `GetQueueUrl` 완료를 기다립니다. SQS 가 안 닿거나 권한이 없으면 컨텍스트가 안 뜹니다. */
    @Test
    fun `SQS 가 안 닿으면 리스너가 기동에서 터진다`() {
        val dead = SqsAsyncClient.builder()
            .region(Region.AP_NORTHEAST_2)
            .endpointOverride(URI.create("http://127.0.0.1:1"))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("x", "x")))
            .build()

        dead.use {
            val container = factory(it) { }.createContainer("아무-큐")

            assertThatThrownBy { container.start() }
                .hasCauseInstanceOf(QueueAttributesResolvingException::class.java)
        }
    }

    private fun send(queue: String, message: OutboxMessage) {
        val producer = SqsMessageProducer(template, SqsProperties(queues = mapOf(DESTINATION to queue)))
        producer.send(ProduceMessageCommand(destination = DESTINATION, message = message, groupKey = null))
    }

    private fun listen(queue: String, onMessage: (OutboxMessage) -> Unit): SqsMessageListenerContainer<OutboxMessage> {
        val container = factory(client, onMessage).createContainer(queue)
        container.start()
        containers += container
        return container
    }

    private fun factory(client: SqsAsyncClient, onMessage: (OutboxMessage) -> Unit) =
        SqsMessageListenerContainerFactory.builder<OutboxMessage>()
            .sqsAsyncClient(client)
            .messageListener(MessageListener { onMessage(it.payload) })
            .configure {
                // 앱은 Spring 의 ObjectMapper 를 꽂습니다. 맨몸 매퍼는 Kotlin 모듈이 없어 data class 를 못 만듭니다
                it.messageConverter(converter())
                // 기본값 `CREATE` 를 그대로 두면 없는 큐를 만들어 버려 검사가 통과합니다
                it.queueNotFoundStrategy(QueueNotFoundStrategy.FAIL)
            }
            .build()

    private fun dlqUrl(url: String) = "$url-dlq"

    private fun converter() = SqsMessagingMessageConverter(jacksonMapperBuilder().build())

    private fun visible(url: String): Int = client.getQueueAttributes {
        it.queueUrl(url).attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES)
    }.get().attributes()[QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES]!!.toInt()

    private fun message(eventId: Long) = OutboxMessage(
        eventId = eventId,
        eventType = "MEMBER_INVITED",
        aggregateId = "0HZX2K7M9Q4AA",
        payload = mapOf("invitationId" to "0HZX2K7M9Q4AB"),
    )

    companion object {
        private const val DESTINATION = Destination.OUTBOUND
        private val TIMEOUT: Duration = Duration.ofSeconds(30)

        private val AFTER_VISIBILITY: Duration = Duration.ofSeconds(2)
    }
}
