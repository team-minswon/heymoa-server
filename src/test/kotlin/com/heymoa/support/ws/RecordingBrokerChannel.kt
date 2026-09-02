package com.heymoa.support.ws

import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.support.AbstractSubscribableChannel
import org.springframework.messaging.support.ChannelInterceptor
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 브로커로 나가는 메시지를 **엿본다.** `SimpMessagingTemplate.convertAndSend` 가 미는 자리다.
 *
 * ★ **빈을 갈아끼우지 않고 인터셉터를 더한다.** `@MockkBean` 으로 `SimpMessagingTemplate` 을
 * 잡으면 그 검사 하나가 **Spring 컨텍스트를 하나 더 띄운다**(rule `testing`). 여기는 관찰만
 * 하므로 `AbstractIntegrationTest` 가 통째로 `@Import` 해도 안전하고, 그러면 캐시 키가 모든
 * 통합 검사에서 똑같이 바뀌어 **컨텍스트 수가 안 는다.**
 *
 * 덤으로 더 강해진다 — 진짜 `SimpMessagingTemplate` 과 진짜 변환기가 도는 것을 본다.
 * 그래서 [Delivered.payload] 는 DTO 가 아니라 **변환된 뒤의 것**(JSON)이다.
 */
class RecordingBrokerChannel {
    private val delivered = ConcurrentLinkedQueue<Delivered>()

    data class Delivered(val destination: String, val payload: String)

    fun record(message: Message<*>) {
        val destination = SimpMessageHeaderAccessor.getDestination(message.headers) ?: return
        val body = message.payload
        val payload = if (body is ByteArray) String(body) else body.toString()
        delivered += Delivered(destination, payload)
    }

    fun reset() = delivered.clear()

    fun on(destination: String): List<String> = delivered.filter { it.destination == destination }.map { it.payload }

    /**
     * [destination] 으로 [count] 개가 올 때까지 기다린다. 시간 안에 못 채우면 `false`.
     *
     * **넘치는지는 안 본다** — 「두 번 오지 않는다」를 보려면 한 개를 기다린 뒤 잠깐 더 두고
     * 세야 한다. 기다림에 그 판정을 섞으면 그 검사가 무엇을 지키는지 흐려진다.
     */
    fun awaitAtLeast(destination: String, count: Int, timeout: Duration = Duration.ofSeconds(5)): Boolean {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            if (on(destination).size >= count) return true
            Thread.sleep(POLL_MILLIS)
        }
        return on(destination).size >= count
    }

    private companion object {
        const val POLL_MILLIS = 20L
    }
}

@TestConfiguration
class RecordingBrokerChannelConfig(
    @param:Qualifier("brokerChannel") private val brokerChannel: AbstractSubscribableChannel,
) : SmartInitializingSingleton {
    private val recorder = RecordingBrokerChannel()

    @Bean
    fun recordingBrokerChannel(): RecordingBrokerChannel = recorder

    override fun afterSingletonsInstantiated() {
        brokerChannel.addInterceptor(
            object : ChannelInterceptor {
                override fun preSend(message: Message<*>, channel: MessageChannel): Message<*> {
                    recorder.record(message)
                    return message
                }
            },
        )
    }
}
