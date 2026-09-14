package com.heymoa.outbox.infra.sqs

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.support.sqs.MiniStackContainer
import io.awspring.cloud.sqs.config.SqsMessageListenerContainerFactory
import io.awspring.cloud.sqs.listener.MessageListener
import io.awspring.cloud.sqs.listener.SqsMessageListenerContainer
import io.awspring.cloud.sqs.operations.SqsTemplate
import io.awspring.cloud.sqs.support.converter.SqsMessagingMessageConverter
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import software.amazon.awssdk.services.sqs.SqsAsyncClient
import software.amazon.awssdk.services.sqs.model.QueueAttributeName
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 실제 소켓으로 SQS 왕복을 본다. DB 가 필요 없으므로 기반 클래스 없이 `IT` 다.
 *
 * **목으로는 못 보는 것만 여기 둔다** -- 봉투가 직렬화를 건너 그대로 돌아오나, 이름으로 큐를
 * 찾나, 실패했을 때 정말로 안 지워지고 다시 오나. 소비자를 고르는 분기는
 * [SqsMessageListenerTest] 가 컨테이너 없이 본다.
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
        // 성공했으면 지운다 -- 안 지우면 visibility 가 지나고 다시 온다
        await().atMost(TIMEOUT).untilAsserted { assertThat(visible(url)).isZero() }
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
     * APP-589 가 명시적으로 정한 성질이다 -- 큐를 못 쓰는 순간에도 앱은 뜨고 **큐와 무관한
     * 기능은 산다.** 그때는 손으로 든 루프가 URL 을 늦게 풀어서 지켰는데, 지금은 리스너
     * 컨테이너가 지킨다. 프레임워크를 올릴 때 이게 깨지면 SQS 권한 하나로 전체가 안 뜬다.
     */
    @Test
    fun `큐가 없어도 리스너는 뜬다`() {
        val container = listen("존재하지-않는-큐") { }

        assertThat(container.isRunning).isTrue()
    }

    private fun send(queue: String, message: OutboxMessage) {
        val producer = SqsMessageProducer(template, SqsProperties(queues = mapOf(DESTINATION to queue)))
        producer.send(ProduceMessageCommand(destination = DESTINATION, message = message, groupKey = null))
    }

    private fun listen(queue: String, onMessage: (OutboxMessage) -> Unit): SqsMessageListenerContainer<OutboxMessage> {
        val factory = SqsMessageListenerContainerFactory.builder<OutboxMessage>()
            .sqsAsyncClient(client)
            .messageListener(MessageListener { onMessage(it.payload) })
            // **앱은 Spring 의 ObjectMapper 를 꽂는다.** 맨몸 매퍼는 Kotlin 모듈이 없어서
            // data class 를 못 만든다 -- 여기서 안 맞추면 검사가 직렬화를 안 보게 된다
            .configure { it.messageConverter(converter()) }
            .build()
        val container = factory.createContainer(queue)
        container.start()
        containers += container
        return container
    }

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
        private const val DESTINATION = "outbound"
        private val TIMEOUT: Duration = Duration.ofSeconds(30)
    }
}
