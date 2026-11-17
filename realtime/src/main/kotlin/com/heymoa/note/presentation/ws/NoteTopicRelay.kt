package com.heymoa.note.presentation.ws

import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.shared.domain.UserAccessRevocation
import com.heymoa.transcription.presentation.ws.UserRevocationSocketCloser
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.connection.MessageListener
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.listener.ChannelTopic
import org.springframework.data.redis.listener.PatternTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** STOMP simple broker 의 구독자 목록은 그 JVM 안에만 있어 팬아웃을 Valkey 로 뺍니다. 발행한 인스턴스도 자기 것을 구독으로 되받습니다. */
@Component
class NoteTopicRelay(
    private val redisTemplate: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val metrics: NoteTopicMetrics,
) {
    fun publish(noteId: String, message: NoteTopicMessage) {
        try {
            redisTemplate.convertAndSend(channel(noteId), objectMapper.writeValueAsString(message))
        } catch (e: Exception) {
            metrics.publishFailed(e)
            throw e
        }
    }

    companion object {
        const val CHANNEL_PREFIX = "heymoa:note:"
        const val CHANNEL_PATTERN = "${CHANNEL_PREFIX}*"

        fun channel(noteId: String) = "$CHANNEL_PREFIX$noteId"
    }
}

@Component
class NoteTopicSubscriber(
    private val messagingTemplate: SimpMessagingTemplate,
    private val objectMapper: ObjectMapper,
    private val metrics: NoteTopicMetrics,
) : MessageListener {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun onMessage(message: Message, pattern: ByteArray?) {
        val noteId = String(message.channel).removePrefix(NoteTopicRelay.CHANNEL_PREFIX)
        var type: String? = null
        runCatching {
            val frame = objectMapper.readValue(message.body, NoteTopicMessage::class.java)
            type = frame.type
            messagingTemplate.convertAndSend("/topic/notes/$noteId", frame)
        }.onSuccess {
            metrics.delivered(type!!)
        }.onFailure {
            metrics.deliveryFailed(type)
            log.warn("노트 토픽 배달 실패: noteId={}, exception={}", noteId, it.javaClass.simpleName)
        }
    }
}

@Configuration
class NoteTopicRelayConfig {
    @Bean(destroyMethod = "shutdown")
    fun noteTopicRelayExecutor(): ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "note-topic-relay") }

    /**
     * 배달을 단일 스레드로 묶어 같은 노트의 partial 순서를 지킵니다. `subscriptionExecutor` 를 따로 주지 않으면
     * `taskExecutor` 를 같이 써 끝나지 않는 구독 작업이 그 스레드를 물고, 둘 다 안 주면 `SimpleAsyncTaskExecutor` 가 메시지마다 스레드를 띄웁니다.
     */
    @Bean
    fun noteTopicListenerContainer(
        connectionFactory: RedisConnectionFactory,
        subscriber: NoteTopicSubscriber,
        metrics: NoteTopicMetrics,
        revocations: UserRevocationSocketCloser,
        @Qualifier("noteTopicRelayExecutor") executor: ExecutorService,
    ): RedisMessageListenerContainer = RedisMessageListenerContainer().apply {
        // Lettuce 가 구독 연결을 스스로 다시 붙이고 구독을 복구하므로 컨테이너에서는 단절이 안 보입니다
        (connectionFactory as? LettuceConnectionFactory)?.requiredNativeClient
            ?.addListener(metrics.subscriptionListener())
        setConnectionFactory(connectionFactory)
        setTaskExecutor(executor)
        setSubscriptionExecutor(SimpleAsyncTaskExecutor("note-topic-subscribe-"))
        addMessageListener(subscriber, PatternTopic(NoteTopicRelay.CHANNEL_PATTERN))
        addMessageListener(revocations, ChannelTopic(UserAccessRevocation.CHANNEL))
    }
}
