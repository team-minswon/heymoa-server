package com.heymoa.config

import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.presentation.api.AgentChatStreamPump
import com.heymoa.transcription.application.TranscriptionStreamHandler
import com.heymoa.transcription.infra.ecs.EcsTaskMetadataClient
import com.heymoa.transcription.presentation.scheduler.TranscriptionDrainScheduler
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.test.util.ReflectionTestUtils
import java.time.Clock
import java.time.Duration
import java.util.function.Supplier
import kotlin.random.Random

/** 실행 순서는 빈 등록 순서가 아니라 `@Order` 가 정합니다. 일부러 드레인을 먼저 등록하고 이름도 앞서게 해 `@Order` 가 빠지면 깨지게 합니다. */
class ShutdownListenerOrderTest {
    @Test
    fun `컨텍스트가 닫히면 종료 드레인이 돌 때 채팅 펌프의 종료 창 예약이 이미 끝나 있다`() {
        var pump: AgentChatStreamPump? = null
        val reservedWhenDrained = mutableListOf<Boolean>()
        val handler = mockk<TranscriptionStreamHandler>(relaxed = true)
        every { handler.drainAll(any()) } answers {
            reservedWhenDrained += ReflectionTestUtils.getField(pump!!, "closeWindow") != null
        }

        AnnotationConfigApplicationContext().use { context ->
            context.registerBean(
                "a-drain",
                TranscriptionDrainScheduler::class.java,
                Supplier {
                    TranscriptionDrainScheduler(
                        mockk<EcsTaskMetadataClient>(),
                        handler,
                        Clock.systemUTC(),
                        mockk<ApplicationEventPublisher>(),
                    )
                },
            )
            context.registerBean(
                "z-pump",
                AgentChatStreamPump::class.java,
                Supplier {
                    AgentChatStreamPump(
                        mockk<AgentChatStreamReader>(),
                        mockk<SettleAgentChatTurnHandler>(),
                        mockk<AgentChatTurnRepository>(),
                        Duration.ofMillis(100),
                        Duration.ofMillis(10),
                        Clock.systemUTC(),
                        Random.Default,
                    ).also { pump = it }
                },
            )
            context.refresh()
        }

        assertThat(reservedWhenDrained).containsExactly(true)
    }
}
