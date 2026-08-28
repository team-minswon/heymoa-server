package com.heymoa.transcription.presentation.ws

import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.note.presentation.ws.NoteTopicProperties
import com.heymoa.note.presentation.ws.NoteTopicSubscriptionInterceptor
import com.heymoa.transcription.infra.TranscriptionProperties
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean
import org.springframework.messaging.simp.config.MessageBrokerRegistry
import org.springframework.messaging.simp.config.SimpleBrokerRegistration
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.time.Duration
import java.util.concurrent.ThreadPoolExecutor

class TranscriptionStompConfigTest {
    @Test
    fun `STOMP heartbeat scheduler는 일반 scheduled 작업의 기본 scheduler가 아니다`() {
        val bean = TranscriptionStompConfig::class.java
            .getDeclaredMethod("transcriptionStompTaskScheduler")
            .getAnnotation(Bean::class.java)

        assertThat(bean.name + bean.value).containsExactly("transcriptionStompTaskScheduler")
    }

    @Test
    fun `일반 scheduled 작업은 heartbeat와 별도인 pool 2 scheduler를 사용한다`() {
        val config = config()
        val method = TranscriptionStompConfig::class.java.declaredMethods.single {
            val bean = it.getAnnotation(Bean::class.java)
            bean != null && "taskScheduler" in bean.name + bean.value
        }

        assertThat(method.name).isEqualTo("applicationTaskScheduler")
        val scheduler = method.invoke(config) as ThreadPoolTaskScheduler
        scheduler.initialize()
        try {
            assertThat(scheduler.scheduledThreadPoolExecutor.corePoolSize).isEqualTo(2)
        } finally {
            scheduler.shutdown()
        }
    }

    @Test
    fun `outbound queue 포화는 메시지를 거부하지 않고 호출자에게 backpressure를 건다`() {
        val config = config()

        val executor = config.noteTopicOutboundExecutor()
        executor.initialize()
        try {
            assertThat(executor.corePoolSize).isEqualTo(4)
            assertThat(executor.maxPoolSize).isEqualTo(4)
            assertThat(executor.threadPoolExecutor.queue.remainingCapacity()).isEqualTo(1_000)
            assertThat(executor.threadPoolExecutor.rejectedExecutionHandler)
                .isInstanceOf(ThreadPoolExecutor.CallerRunsPolicy::class.java)
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `broker publish 순서를 보존한다`() {
        val registry = mockk<MessageBrokerRegistry>()
        val broker = mockk<SimpleBrokerRegistration>()
        every { registry.enableSimpleBroker("/queue", "/topic") } returns broker
        every { broker.setTaskScheduler(any()) } returns broker
        every { broker.setHeartbeatValue(any()) } returns broker
        every { registry.setApplicationDestinationPrefixes("/app") } returns registry
        every { registry.setUserDestinationPrefix("/user") } returns registry
        every { registry.setPreservePublishOrder(true) } returns registry

        config().configureMessageBroker(registry)

        verify(exactly = 1) { registry.setPreservePublishOrder(true) }
    }

    private fun config() = TranscriptionStompConfig(
        mockk<AuthProperties>(),
        mockk<TranscriptionProperties>(),
        NoteTopicProperties(
            subscriptionRevalidationInterval = Duration.ofSeconds(30),
            maxSubscribersPerNote = 100,
            outbound = NoteTopicProperties.OutboundProperties(4, 4, 1_000),
        ),
        mockk<NoteTopicSubscriptionInterceptor>(),
    )
}
