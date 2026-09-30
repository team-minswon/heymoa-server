package com.heymoa.transcription.presentation.ws

import com.heymoa.common.infra.AuthProperties
import com.heymoa.note.presentation.ws.NoteTopicProperties
import com.heymoa.note.presentation.ws.NoteTopicSubscriptionInterceptor
import com.heymoa.transcription.infra.TranscriptionProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.web.server.servlet.ServletWebServerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.SimpleAsyncTaskExecutor
import org.springframework.messaging.simp.config.ChannelRegistration
import org.springframework.messaging.simp.config.MessageBrokerRegistry
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker
import org.springframework.web.socket.config.annotation.StompEndpointRegistry
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean
import java.util.concurrent.ThreadPoolExecutor

@Configuration
@EnableWebSocketMessageBroker
class TranscriptionStompConfig(
    private val authProperties: AuthProperties,
    private val properties: TranscriptionProperties,
    private val noteTopicProperties: NoteTopicProperties,
    private val noteTopicSubscriptionInterceptor: NoteTopicSubscriptionInterceptor,
    private val socketRegistry: TranscriptionSocketRegistry,
) : WebSocketMessageBrokerConfigurer {
    override fun configureMessageBroker(registry: MessageBrokerRegistry) {
        registry.enableSimpleBroker("/queue", "/topic")
            .setTaskScheduler(transcriptionStompTaskScheduler())
            .setHeartbeatValue(longArrayOf(10_000, 10_000))
        registry.setApplicationDestinationPrefixes("/app")
        registry.setUserDestinationPrefix("/user")
        registry.setPreservePublishOrder(true)
    }

    override fun registerStompEndpoints(registry: StompEndpointRegistry) {
        registry.addEndpoint("/ws/transcriptions")
            .setAllowedOrigins(*authProperties.cors.allowedOrigins.toTypedArray())
        registry.setPreserveReceiveOrder(true)
    }

    override fun configureClientInboundChannel(registration: ChannelRegistration) {
        registration.interceptors(noteTopicSubscriptionInterceptor)
        registration.executor(stompInboundExecutor())
    }

    override fun configureClientOutboundChannel(registration: ChannelRegistration) {
        registration.taskExecutor(noteTopicOutboundExecutor())
    }

    override fun configureWebSocketTransport(registration: WebSocketTransportRegistration) {
        val limits = properties.websocket
        registration
            .addDecoratorFactory(socketRegistry::decorate)
            .setMessageSizeLimit(stompFrameLimit())
            .setSendTimeLimit(limits.sendTimeLimit.toMillis().toInt())
            .setSendBufferSizeLimit(limits.sendBufferSize.toBytes().toInt())
    }

    @Bean("transcriptionStompTaskScheduler")
    fun transcriptionStompTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-stomp-heartbeat-")
    }

    @Bean("noteTopicRevalidationScheduler")
    fun noteTopicRevalidationScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("note-topic-revalidation-")
    }

    /** 구독 인가처럼 DB 를 기다리는 처리가 플랫폼 스레드를 쥐고 오디오 프레임을 막지 않게 가상 스레드로 돌린다. */
    @Bean(destroyMethod = "close")
    fun stompInboundExecutor(): SimpleAsyncTaskExecutor = SimpleAsyncTaskExecutor("stomp-inbound-").apply {
        setVirtualThreads(true)
    }

    @Bean
    fun noteTopicOutboundExecutor(): ThreadPoolTaskExecutor {
        val outbound = noteTopicProperties.outbound
        return ThreadPoolTaskExecutor().apply {
            corePoolSize = outbound.corePoolSize
            maxPoolSize = outbound.maxPoolSize
            queueCapacity = outbound.queueCapacity
            setRejectedExecutionHandler(ThreadPoolExecutor.CallerRunsPolicy())
            setThreadNamePrefix("stomp-outbound-")
        }
    }

    @Bean
    @ConditionalOnBean(ServletWebServerFactory::class)
    fun createWebSocketContainer(): ServletServerContainerFactoryBean = ServletServerContainerFactoryBean().apply {
        val limits = properties.websocket
        setMaxBinaryMessageBufferSize(stompFrameLimit())
        setMaxTextMessageBufferSize(limits.maxTextMessageSize.toBytes().toInt())
        setMaxSessionIdleTimeout(limits.idleTimeout.toMillis())
    }

    private fun stompFrameLimit(): Int {
        val limits = properties.websocket
        return (limits.maxBinaryMessageSize.toBytes() + limits.maxTextMessageSize.toBytes()).toInt()
    }
}
