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

@Component
@ConditionalOnProperty("user-event-stream.enabled", havingValue = "true")
class EventStreamHintSubscriber(private val registry: EventStreamRegistry) : MessageListener {
    override fun onMessage(message: Message, pattern: ByteArray?) {
        val channel = String(message.channel)
        if (channel == UserAccessRevocation.CHANNEL) return registry.revoke(String(message.body))
        registry.dispatch(channel, message.body)
    }

    /** Pub/Sub 연결만 봅니다. Lettuce 가 스스로 다시 붙이고 구독을 되살려 컨테이너에서는 단절이 안 보입니다. */
    fun subscriptionListener(): RedisConnectionStateListener = object : RedisConnectionStateListener {
        override fun onRedisDisconnected(connection: RedisChannelHandler<*, *>) {
            if (connection is StatefulRedisPubSubConnection<*, *>) registry.subscriptionLost()
        }
    }
}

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
