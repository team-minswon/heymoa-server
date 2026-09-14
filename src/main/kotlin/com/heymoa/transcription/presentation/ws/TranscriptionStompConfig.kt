package com.heymoa.transcription.presentation.ws

import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.note.presentation.ws.NoteTopicProperties
import com.heymoa.note.presentation.ws.NoteTopicSubscriptionInterceptor
import com.heymoa.transcription.infra.TranscriptionProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.web.servlet.server.ServletWebServerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
    }

    override fun configureClientOutboundChannel(registration: ChannelRegistration) {
        registration.taskExecutor(noteTopicOutboundExecutor())
    }

    override fun configureWebSocketTransport(registration: WebSocketTransportRegistration) {
        val limits = properties.websocket
        registration
            .setMessageSizeLimit(stompFrameLimit())
            .setSendTimeLimit(limits.sendTimeLimit.toMillis().toInt())
            .setSendBufferSizeLimit(limits.sendBufferSize.toBytes().toInt())
    }

    @Bean("transcriptionStompTaskScheduler")
    fun transcriptionStompTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("transcription-stomp-heartbeat-")
    }

    /**
     * **이 빈은 앱 전체의 `@Scheduled` 기본 풀이다.** 이름이 `taskScheduler` 라 Spring 기본 빈을
     * 덮는다 -- 파일 이름만 보면 WebSocket 설정이지만 도메인 전부의 주기 작업이 여기 올라탄다.
     *
     * 크기는 **같이 길어질 수 있는 작업 수 + 짧은 것들이 밀리지 않을 여유**다. 화자 분리의
     * 조립(몇 분)과 결과 재조회(업체 API 를 건수만큼 동기로)가 같은 주기라 둘이 같이 깨어나
     * 두 스레드를 문다. 남은 짧은 주기 작업들과, 분석 apply 마다 이 풀에 얹히는 kick 이
     * 그 뒤에 서지 않아야 한다.
     *
     * 늦으면 **외부 상한을 넘겨 사용자 작업이 끊기는** 것은 이 풀에 두지 않는다. keepalive 가
     * 그래서 전용 풀로 나갔다 (`TranscriptionKeepaliveSchedulerConfig`).
     */
    @Bean("taskScheduler")
    fun applicationTaskScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 4
        setThreadNamePrefix("application-scheduler-")
    }

    @Bean("noteTopicRevalidationScheduler")
    fun noteTopicRevalidationScheduler(): ThreadPoolTaskScheduler = ThreadPoolTaskScheduler().apply {
        poolSize = 1
        setThreadNamePrefix("note-topic-revalidation-")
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
