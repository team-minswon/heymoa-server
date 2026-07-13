package com.heymoa.transcription.presentation.ws

import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.transcription.infra.TranscriptionProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.web.servlet.server.ServletWebServerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean

@Configuration
@EnableWebSocket
class TranscriptionWebSocketConfig(
    private val handler: TranscriptionWebSocketHandler,
    private val authProperties: AuthProperties,
) : WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry.addHandler(handler, "/ws/transcription-sessions/{sessionId}")
            .setAllowedOrigins(*authProperties.cors.allowedOrigins.toTypedArray())
    }

    @Bean
    @ConditionalOnBean(ServletWebServerFactory::class)
    fun createWebSocketContainer(properties: TranscriptionProperties): ServletServerContainerFactoryBean =
        ServletServerContainerFactoryBean().apply {
            val limits = properties.websocket
            setMaxBinaryMessageBufferSize(limits.maxBinaryMessageSize.toBytes().toInt())
            setMaxTextMessageBufferSize(limits.maxTextMessageSize.toBytes().toInt())
            setMaxSessionIdleTimeout(limits.idleTimeout.toMillis())
        }
}
