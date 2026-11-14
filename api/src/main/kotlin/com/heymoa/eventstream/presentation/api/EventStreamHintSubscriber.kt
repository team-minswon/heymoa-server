package com.heymoa.eventstream.presentation.api

import com.heymoa.shared.domain.UserAccessRevocation
import com.heymoa.shared.domain.UserEventHint
import io.lettuce.core.RedisChannelHandler
import io.lettuce.core.RedisConnectionStateListener
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.connection.MessageListener
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.listener.ChannelTopic
import org.springframework.data.redis.listener.PatternTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import org.springframework.stereotype.Component
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** 인스턴스당 하나. 받은 힌트를 레지스트리에 넘겨 로컬 연결로 나눠 준다 (APP-1331). */
@Component
@ConditionalOnProperty("user-event-stream.enabled", havingValue = "true")
class EventStreamHintSubscriber(private val registry: EventStreamRegistry) : MessageListener {
    override fun onMessage(message: Message, pattern: ByteArray?) {
        val channel = String(message.channel)
        if (channel == UserAccessRevocation.CHANNEL) return registry.revoke(String(message.body))
        registry.dispatch(channel, message.body)
    }

    /** Pub/Sub 연결만 본다. Lettuce 가 스스로 다시 붙이고 구독을 되살리므로 컨테이너에서는 단절이 안 보인다. */
    fun subscriptionListener(): RedisConnectionStateListener = object : RedisConnectionStateListener {
        override fun onRedisDisconnected(connection: RedisChannelHandler<*, *>) {
            if (connection is StatefulRedisPubSubConnection<*, *>) registry.subscriptionLost()
        }
    }
}

/**
 * 노트 토픽 컨테이너(realtime)와 별개로 하나 더 둔다 — `api` 와 `realtime` 은 서로를 모른다. 배달은 단일 스레드다. 레지스트리는
 * 연결의 대기 집합에 넣고 깨우기만 해서 막히지 않는다. 구독 작업은 끝나지 않으므로 실행기를 따로 준다(노트 토픽과 같은 이유).
 */
@Configuration
@ConditionalOnProperty("user-event-stream.enabled", havingValue = "true")
class EventStreamHintSubscriberConfig {
    @Bean(destroyMethod = "shutdown")
    fun eventStreamRelayExecutor(): ExecutorService =
        Executors.newSingleThreadExecutor { Thread(it, "event-stream-relay") }

    @Bean
    fun eventStreamHintListenerContainer(
        connectionFactory: RedisConnectionFactory,
        subscriber: EventStreamHintSubscriber,
        @Qualifier("eventStreamRelayExecutor") executor: ExecutorService,
    ): RedisMessageListenerContainer = RedisMessageListenerContainer().apply {
        (connectionFactory as? LettuceConnectionFactory)?.requiredNativeClient
            ?.addListener(subscriber.subscriptionListener())
        setConnectionFactory(connectionFactory)
        setTaskExecutor(executor)
        setSubscriptionExecutor(SimpleAsyncTaskExecutor("event-stream-subscribe-"))
        addMessageListener(subscriber, PatternTopic("${UserEventHint.CHANNEL_PREFIX}*"))
        addMessageListener(subscriber, ChannelTopic(UserAccessRevocation.CHANNEL))
    }
}
