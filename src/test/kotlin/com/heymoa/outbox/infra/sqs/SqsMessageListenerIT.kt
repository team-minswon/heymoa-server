package com.heymoa.outbox.infra.sqs

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.heymoa.outbox.application.MessageConsumer
import com.heymoa.outbox.application.OutboxMessage
import com.heymoa.outbox.application.ProduceMessageCommand
import com.heymoa.support.sqs.ElasticMqContainer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import software.amazon.awssdk.services.sqs.SqsClient
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 발행 → 수신 → 삭제 한 바퀴를 **실제 소켓으로** 본다. 목으로는 이 이슈의 핵심인
 * 「실패한 메시지가 안 지워지고 다시 배달되는가」를 존재조차 확인할 수 없다.
 *
 * Spring 컨텍스트를 안 띄운다 -- DB 가 필요 없고, 띄우면 컨텍스트가 한 벌 더 뜬다.
 */
class SqsMessageListenerIT {
    private val objectMapper = ObjectMapper().registerKotlinModule()
    private val client: SqsClient = SqsConfig.build(ElasticMqContainer.properties(emptyMap()))
    private val started = mutableListOf<SqsMessageListener>()

    @AfterEach
    fun stopListeners() {
        started.forEach { it.stop() }
        started.clear()
    }

    private class Recording(override val destination: String, override val eventType: String) : MessageConsumer {
        val seen = CopyOnWriteArrayList<OutboxMessage>()
        private val failing = AtomicBoolean(false)

        fun failFromNow() = failing.set(true)

        fun succeedFromNow() = failing.set(false)

        override fun consume(message: OutboxMessage) {
            // **플래그를 먼저 읽는다.** seen 에 먼저 넣으면 검사 스레드가 그것을 보고
            // succeedFromNow() 를 부른 뒤에 여기서 읽게 돼, 실패시키려던 첫 소비가 성공한다
            val shouldFail = failing.get()
            seen += message
            if (shouldFail) throw IllegalStateException("소비 실패")
        }
    }

    private fun until(seconds: Long = 20, check: () -> Boolean) {
        val deadline = System.nanoTime() + seconds * 1_000_000_000
        while (System.nanoTime() < deadline) {
            if (check()) return
            Thread.sleep(POLL_MILLIS)
        }
        throw AssertionError("${seconds}초 안에 조건이 만족되지 않았습니다")
    }

    private fun queue(name: String): String = name.also { client.createQueue { q -> q.queueName(it) } }

    private fun wire(queueName: String, vararg consumers: MessageConsumer): SqsMessageProducer {
        val properties = ElasticMqContainer.properties(mapOf(DESTINATION to queueName))
        val urls = SqsQueueUrls(client, properties)
        SqsMessageListener(client, urls, properties, objectMapper, consumers.toList())
            .also { started += it }
            .start()
        return SqsMessageProducer(client, urls, objectMapper)
    }

    private fun message(eventType: String, eventId: Long = 1L) = ProduceMessageCommand(
        destination = DESTINATION,
        message = OutboxMessage(eventId, eventType, AGGREGATE_ID, mapOf("noteId" to GROUP_KEY)),
        groupKey = GROUP_KEY,
    )

    /** 안 지워진 것과 처리 중인 것을 같이 센다. 둘을 안 더하면 「지워졌다」를 일찍 단정한다. */
    private fun remaining(queueName: String): Int = client.getQueueAttributes {
        it.queueUrl(client.getQueueUrl { url -> url.queueName(queueName) }.queueUrl())
            .attributeNamesWithStrings("ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible")
    }.attributesAsStrings().values.sumOf { v -> v.toInt() }

    @Test
    fun `보낸 봉투가 그대로 와서 소비되고 지워진다`() {
        val name = queue("round-trip")
        val consumer = Recording(DESTINATION, EVENT_TYPE)
        val producer = wire(name, consumer)

        producer.send(message(EVENT_TYPE, eventId = 42))

        until { consumer.seen.isNotEmpty() }
        val received = consumer.seen.single()
        assertThat(received.eventId).isEqualTo(42)
        assertThat(received.eventType).isEqualTo(EVENT_TYPE)
        assertThat(received.aggregateId).isEqualTo(AGGREGATE_ID)
        assertThat(received.payload).isEqualTo(mapOf("noteId" to GROUP_KEY))

        until { remaining(name) == 0 }
    }

    /** 실패한 것을 지우면 조용히 사라진다. 안 지워야 재배달되고, 상한을 넘기면 DLQ 로 간다. */
    @Test
    fun `소비가 실패하면 안 지우고 다시 배달된다`() {
        val name = queue("redelivery")
        val consumer = Recording(DESTINATION, EVENT_TYPE).also { it.failFromNow() }
        val producer = wire(name, consumer)

        producer.send(message(EVENT_TYPE))
        until { consumer.seen.isNotEmpty() }

        consumer.succeedFromNow()

        until(seconds = 60) { consumer.seen.size > 1 && remaining(name) == 0 }
    }

    /** 모르는 종류를 지워 버리면 조용히 사라진다. 남겨야 재배달 상한을 넘겨 DLQ 로 간다. */
    @Test
    fun `모르는 이벤트 종류는 삼키지 않고 큐에 남는다`() {
        val name = queue("unknown-type")
        val producer = wire(name, Recording(DESTINATION, EVENT_TYPE))

        producer.send(message("아무도_모르는_종류"))

        Thread.sleep(3_000)
        assertThat(remaining(name)).isEqualTo(1)
    }

    @Test
    fun `소비자가 없는 큐는 폴링하지 않는다`() {
        val name = queue("no-consumer")
        val properties = ElasticMqContainer.properties(mapOf(DESTINATION to name))
        val urls = SqsQueueUrls(client, properties)
        SqsMessageListener(client, urls, properties, objectMapper, emptyList()).also { started += it }.start()

        SqsMessageProducer(client, urls, objectMapper).send(message(EVENT_TYPE))

        Thread.sleep(3_000)
        assertThat(remaining(name)).isEqualTo(1)
    }

    companion object {
        private const val DESTINATION = "q"
        private const val EVENT_TYPE = "MEMBER_INVITED"
        private const val AGGREGATE_ID = "0K5WQ9B3J6R0X"
        private const val GROUP_KEY = "0K5WQ8M2H4T7Z"
        private const val POLL_MILLIS = 200L
    }
}
