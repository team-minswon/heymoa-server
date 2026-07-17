package com.heymoa.transcription.presentation.ws

import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.transcription.infra.TranscriptionProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.web.servlet.server.ServletWebServerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.messaging.simp.config.MessageBrokerRegistry
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker
import org.springframework.web.socket.config.annotation.StompEndpointRegistry
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean

@Configuration
@EnableWebSocketMessageBroker
class TranscriptionStompConfig(
    private val authProperties: AuthProperties,
    private val properties: TranscriptionProperties,
) : WebSocketMessageBrokerConfigurer {
    override fun configureMessageBroker(registry: MessageBrokerRegistry) {
        registry.enableSimpleBroker("/queue")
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

    override fun configureWebSocketTransport(registration: WebSocketTransportRegistration) {
        val limits = properties.websocket
        registration
            .setMessageSizeLimit(stompFrameLimit())
            .setSendTimeLimit(limits.sendTimeLimit.toMillis().toInt())
            .setSendBufferSizeLimit(limits.sendBufferSize.toBytes().toInt())
    }

    @Bean
    fun transcriptionStompTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-stomp-heartbeat-")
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
