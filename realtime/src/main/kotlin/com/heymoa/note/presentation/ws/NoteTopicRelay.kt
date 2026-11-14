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

/**
 * 노트 토픽 팬아웃을 JVM 밖으로 뺀다.
 *
 * STOMP simple broker 의 구독자 목록은 그 JVM 안에만 있다. 2대가 되면 `/topic/notes/{id}` 가
 * 자기 JVM 에 붙은 절반에게만 닿고, 나머지 절반은 오류 없이 화면이 멈춘다.
 *
 * 로컬 지름길을 두지 않는다. 발행한 인스턴스도 자기 것을 구독으로 되받는다. 로컬로 먼저
 * 주고 자기 것을 걸러내는 방식은 필터를 빠뜨리는 순간 프레임이 두 번 가는데, 그 실패는
 * 오류를 안 낸다. 여기서는 거를 것이 아예 없다.
 *
 * 대가는 Valkey 가 죽으면 한 대에서도 화면이 멈추는 것이다. 절반만 도는 화면보다 낫다고
 * 본다 — 누가 보이고 누가 안 보이는지가 붙은 인스턴스로 갈리면 증상이 사람마다 달라진다.
 * 녹음하는 사람은 어느 쪽이든 무사하다(`/user/queue` 는 여기를 안 탄다).
 */
@Component
class NoteTopicRelay(
    private val redisTemplate: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    private val metrics: NoteTopicMetrics,
) {
    /** 실패는 세고 그대로 다시 던진다. 삼킬지는 호출처가 정한다. */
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
            // 컨테이너 기본 오류 처리는 노트를 모른 채 스택만 남긴다. 어느 노트가 조용해졌는지가
            // 이 실패에서 유일하게 쓸모 있는 정보라 여기서 잡는다.
            log.warn("노트 토픽 배달 실패: noteId={}, exception={}", noteId, it.javaClass.simpleName)
        }
    }
}

@Configuration
class NoteTopicRelayConfig {
    @Bean(destroyMethod = "shutdown")
    fun noteTopicRelayExecutor(): ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "note-topic-relay") }

    /**
     * 배달을 단일 스레드로 묶는다. 풀을 물리면 같은 노트의 partial 둘이 뒤바뀌어 배달되고
     * 화면에서 글자가 뒤로 간다. 오류는 안 난다.
     *
     * `subscriptionExecutor` 를 따로 준다. 안 주면 `taskExecutor` 를 같이 쓰는데,
     * 구독 작업은 끝나지 않는 작업이라 단일 스레드를 통째로 물고 배달이 영영 안 돈다.
     *
     * 둘 다 안 주면 기본이 `SimpleAsyncTaskExecutor` 라 메시지마다 스레드를 새로 띄운다.
     * 토큰마다 알림이 오는 자리다.
     */
    @Bean
    fun noteTopicListenerContainer(
        connectionFactory: RedisConnectionFactory,
        subscriber: NoteTopicSubscriber,
        metrics: NoteTopicMetrics,
        revocations: UserRevocationSocketCloser,
        @Qualifier("noteTopicRelayExecutor") executor: ExecutorService,
    ): RedisMessageListenerContainer = RedisMessageListenerContainer().apply {
        // Lettuce 가 구독 연결을 스스로 다시 붙이고 구독을 복구하므로 컨테이너에서는 단절이 안 보인다.
        // 시험 컨텍스트처럼 Lettuce 가 아니면 달 곳이 없다.
        (connectionFactory as? LettuceConnectionFactory)?.requiredNativeClient
            ?.addListener(metrics.subscriptionListener())
        setConnectionFactory(connectionFactory)
        setTaskExecutor(executor)
        setSubscriptionExecutor(SimpleAsyncTaskExecutor("note-topic-subscribe-"))
        addMessageListener(subscriber, PatternTopic(NoteTopicRelay.CHANNEL_PATTERN))
        // 탈퇴 알림도 이 컨테이너가 받는다 — 같은 구독 연결 하나로 충분하다(PRO-69, APP-1378)
        addMessageListener(revocations, ChannelTopic(UserAccessRevocation.CHANNEL))
    }
}
