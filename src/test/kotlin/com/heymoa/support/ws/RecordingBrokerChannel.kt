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

/** 빈을 갈아끼우지 않고 인터셉터를 더합니다. `@MockkBean` 으로 `SimpMessagingTemplate` 을 잡으면 컨텍스트가 하나 더 뜹니다. */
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
