package com.heymoa.outbox.infra.sqs

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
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
import java.net.URI
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 실제 소켓으로 SQS 왕복을 본다. DB 가 필요 없으므로 기반 클래스 없이 `IT` 다.
 *
 * **목으로는 못 보는 것만 여기 둔다** -- 봉투가 직렬화를 건너 그대로 돌아오나, 이름으로 큐를
 * 찾나, 실패했을 때 정말로 안 지워지고 다시 오나. 소비자를 고르는 분기는
 * [com.heymoa.outbox.presentation.consumer.SqsMessageListenerTest] 가 컨테이너 없이 본다.
 */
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
            // 봉투 넷이 직렬화를 건너 그대로 온다
            assertThat(seen.first()).isEqualTo(message(eventId = 11))
        }

        // **큐 깊이가 0 인 것으로는 못 본다** -- 안 지워도 visibility 동안 0 이다.
        // 만료를 지나 보내고 다시 안 오는 것, 그리고 DLQ 에도 안 간 것까지 봐야 삭제다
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
            // 먼저 읽는다 -- 먼저 담으면 단언이 두 번째 배달을 첫 번째로 오해한다
            val shouldFail = failNext.getAndSet(false)
            seen += it
            if (shouldFail) throw IllegalStateException("일부러 실패")
        }

        send(queue, message(eventId = 22))

        await().atMost(TIMEOUT).untilAsserted { assertThat(seen).hasSize(2) }
    }

    @Test
    fun `이름으로 큐를 찾는다`() {
        val queue = "by-name"
        MiniStackContainer.createQueue(client, queue)
        val seen = ConcurrentLinkedQueue<OutboxMessage>()
        listen(queue) { seen += it }

        // URL 이 아니라 이름을 준다. 이름 해석에 `sqs:GetQueueUrl` 이 필요한 이유가 이것이다
        template.send { to -> to.queue(queue).payload(message(eventId = 33)) }

        await().atMost(TIMEOUT).untilAsserted { assertThat(seen).hasSize(1) }
    }

    /**
     * **APP-589 가 정했던 성질이 여기서 뒤집혔다.** 그때는 큐를 못 써도 앱이 떴는데, 리스너
     * 컨테이너는 기동에서 `GetQueueUrl` 완료를 기다린다. SQS 가 안 닿거나 권한이 없으면
     * 컨텍스트가 안 뜬다 -- Postgres·Valkey 와 같은 등급의 기동 의존이 됐다.
     *
     * **이 검사는 그 사실을 박아 둔다.** 프레임워크가 나중에 이것을 늦추면 여기가 빨개지고,
     * 그때 APP-589 의 성질을 되찾을지 다시 판단한다. 급하면 `aws.sqs.listener.enabled=false`
     * 로 리스너만 떼고 띄울 수 있다.
     */
    @Test
    fun `SQS 가 안 닿으면 리스너가 기동에서 터진다`() {
        val dead = SqsAsyncClient.builder()
            .region(Region.AP_NORTHEAST_2)
            .endpointOverride(URI.create("http://127.0.0.1:1"))
            .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("x", "x")))
            .build()

        dead.use {
            val container = factory(it) { }.createContainer("아무-큐")

            // 뿌리는 `ConnectException` 이다 -- 우리가 붙잡으려는 것은 「기동에서 큐 해석을
            // 기다리다 터졌다」는 그 층이다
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
                // **앱은 Spring 의 ObjectMapper 를 꽂는다.** 맨몸 매퍼는 Kotlin 모듈이 없어서
                // data class 를 못 만든다 -- 여기서 안 맞추면 검사가 직렬화를 안 보게 된다
                it.messageConverter(converter())
                // 기본값 `CREATE` 를 그대로 두면 **없는 큐를 만들어 버려** 검사가 통과한다
                it.queueNotFoundStrategy(QueueNotFoundStrategy.FAIL)
            }
            .build()

    private fun dlqUrl(url: String) = "$url-dlq"

    private fun converter() = SqsMessagingMessageConverter().apply { setObjectMapper(jacksonObjectMapper()) }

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

        /** 컨테이너가 만드는 큐의 visibility(1초)보다 넉넉히 길다. 재배달이 있었다면 이 사이에 온다. */
        private val AFTER_VISIBILITY: Duration = Duration.ofSeconds(3)
    }
}
