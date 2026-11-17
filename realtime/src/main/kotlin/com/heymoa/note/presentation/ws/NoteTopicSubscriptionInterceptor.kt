package com.heymoa.note.presentation.ws

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.presentation.ws.dto.NoteSubscriptionRejectedMessage
import com.heymoa.note.presentation.ws.dto.NoteSubscriptionRejectedMessage.Reason
import com.heymoa.shared.application.event.LoadBalancerDrainingEvent
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.transcription.presentation.ws.TranscriptionSocketRegistry
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Lazy
import org.springframework.context.event.EventListener
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessageType
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.ChannelInterceptor
import org.springframework.messaging.support.MessageBuilder
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal
import java.time.Duration
import kotlin.random.Random

@Component
class NoteTopicSubscriptionInterceptor(
    private val noteAccessHandler: NoteAccessHandler,
    properties: NoteTopicProperties,
    private val clientInboundChannel: MessageChannel,
    private val messagingTemplate: SimpMessagingTemplate,
    private val socketRegistry: TranscriptionSocketRegistry,
    private val random: Random,
    private val schedule: (delay: Duration, task: () -> Unit) -> Unit,
) : ChannelInterceptor {
    private val log = LoggerFactory.getLogger(javaClass)

    @Autowired
    constructor(
        noteAccessHandler: NoteAccessHandler,
        properties: NoteTopicProperties,
        @Lazy @Qualifier("clientInboundChannel") clientInboundChannel: MessageChannel,
        @Lazy messagingTemplate: SimpMessagingTemplate,
        socketRegistry: TranscriptionSocketRegistry,
    ) : this(
        noteAccessHandler,
        properties,
        clientInboundChannel,
        messagingTemplate,
        socketRegistry,
        Random.Default,
        ::startAfter,
    )

    private val subscriptions = NoteSubscriptionRegistry(properties.maxSubscribersPerNote)

    val activeSubscriptions: Int get() = subscriptions.size()

    @Volatile
    private var lastRevalidationFailure: String? = null

    override fun preSend(message: Message<*>, channel: MessageChannel): Message<*>? {
        val accessor = StompHeaderAccessor.wrap(message)
        return when (accessor.command) {
            StompCommand.SUBSCRIBE -> authorizeSubscribe(message, accessor)

            StompCommand.SEND -> message.takeIf { accessor.destination?.startsWith("/app/") == true }

            StompCommand.MESSAGE -> null

            StompCommand.UNSUBSCRIBE -> {
                if (message.headers[INTERNAL_REVALIDATION_HEADER] != true) {
                    subscriptions.remove(accessor.sessionId, accessor.subscriptionId)
                }
                message
            }

            StompCommand.DISCONNECT -> {
                subscriptions.removeSession(accessor.sessionId)
                message
            }

            else -> message
        }
    }

    @Scheduled(
        scheduler = "noteTopicRevalidationScheduler",
        fixedDelayString = "\${note-topic.subscription-revalidation-interval:PT30S}",
    )
    fun revalidateSubscriptions() {
        var failureCount = 0
        var failureType: String? = null
        subscriptions.snapshot().groupBy { it.userId to it.noteId }.forEach { (member, userSubscriptions) ->
            val (userId, noteId) = member
            val stillMember = try {
                isMember(userId, noteId)
            } catch (e: Exception) {
                failureCount++
                failureType = e.javaClass.simpleName
                true
            }
            if (!stillMember) userSubscriptions.forEach(::unsubscribeIfCurrent)
        }
        if (failureCount == 0) {
            lastRevalidationFailure = null
        } else {
            if (failureType != lastRevalidationFailure) {
                log.warn("노트 토픽 멤버십 재검증 실패: count={}, exception={}", failureCount, failureType)
            }
            lastRevalidationFailure = failureType
        }
    }

    /** ALB 가 60초 뒤 한꺼번에 끊으면 모든 화면이 같은 순간 다시 붙으므로, 그 전에 세션마다 [PRECLOSE_WINDOW] 안 난수 뒤 닫습니다. */
    @EventListener(LoadBalancerDrainingEvent::class)
    fun closeSubscribersSpread() {
        val sessionIds = subscriptions.snapshot().mapTo(linkedSetOf()) { it.key.sessionId }
        log.info("노트 구독 선제 종료: count={}", sessionIds.size)
        sessionIds.forEach { sessionId ->
            val delay = Duration.ofMillis(random.nextLong(PRECLOSE_WINDOW.toMillis() + 1))
            schedule(delay) { socketRegistry.close(sessionId) }
        }
    }

    @EventListener
    fun disconnect(event: SessionDisconnectEvent) {
        subscriptions.removeSession(event.sessionId)
    }

    private fun authorizeSubscribe(message: Message<*>, accessor: StompHeaderAccessor): Message<*>? {
        val destination = accessor.destination ?: return null
        if (PRIVATE_TRANSCRIPTION_QUEUE.matches(destination) ||
            destination == NoteSubscriptionRejectedMessage.DESTINATION_WITH_USER
        ) {
            return message
        }

        val noteId = NOTE_TOPIC.matchEntire(destination)?.groupValues?.get(1) ?: return null
        val userId = accessor.user?.name?.takeIf { it.isNotBlank() } ?: return null
        val sessionId = accessor.sessionId?.takeIf { it.isNotBlank() } ?: return null
        val subscriptionId = accessor.subscriptionId?.takeIf { it.isNotBlank() } ?: return null
        val member = try {
            isMember(userId, noteId)
        } catch (e: Exception) {
            log.warn("노트 토픽 구독 멤버십 확인 실패: noteId={}, exception={}", noteId, e.javaClass.simpleName)
            return reject(userId, sessionId, noteId, Reason.UNAVAILABLE)
        }
        if (!member) return reject(userId, sessionId, noteId, Reason.NOT_MEMBER)

        val subscription = NoteSubscriptionRegistry.Subscription(
            NoteSubscriptionRegistry.Key(sessionId, subscriptionId),
            userId,
            noteId,
        )
        val refused = subscriptions.register(subscription) ?: return message
        return reject(userId, sessionId, noteId, refused)
    }

    private fun isMember(userId: String, noteId: String): Boolean = try {
        noteAccessHandler.requireNoteMember(userId, noteId)
        true
    } catch (e: Exception) {
        if (e is NoteNotFoundException || e is ProjectNotFoundException || e is WorkspaceNotFoundException) {
            false
        } else {
            throw e
        }
    }

    private fun reject(userId: String, sessionId: String, noteId: String, reason: Reason): Message<*>? {
        runCatching {
            val headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE).apply {
                this.sessionId = sessionId
                setLeaveMutable(true)
            }.messageHeaders
            messagingTemplate.convertAndSendToUser(
                userId,
                NoteSubscriptionRejectedMessage.DESTINATION,
                NoteSubscriptionRejectedMessage(noteId = noteId, reason = reason),
                headers,
            )
        }.onFailure {
            log.warn("노트 토픽 구독 거절 통지 실패: noteId={}, reason={}, exception={}", noteId, reason, it.javaClass.simpleName)
        }
        log.info("노트 토픽 구독 거절: noteId={}, reason={}", noteId, reason)
        return null
    }

    private fun unsubscribeIfCurrent(subscription: NoteSubscriptionRegistry.Subscription) {
        val removed = subscriptions.removeIfCurrent(subscription) {
            val accessor = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE)
            accessor.sessionId = subscription.key.sessionId
            accessor.subscriptionId = subscription.key.subscriptionId
            accessor.user = Principal { subscription.userId }
            accessor.setHeader(INTERNAL_REVALIDATION_HEADER, true)
            try {
                clientInboundChannel.send(MessageBuilder.createMessage(byteArrayOf(), accessor.messageHeaders))
            } catch (exception: Exception) {
                log.warn(
                    "노트 토픽 구독 해제 전송 실패: noteId={}, sessionId={}, exception={}",
                    subscription.noteId,
                    subscription.key.sessionId,
                    exception.javaClass.simpleName,
                )
                false
            }
        }
        if (removed) reject(subscription.userId, subscription.key.sessionId, subscription.noteId, Reason.NOT_MEMBER)
    }

    private companion object {
        val PRECLOSE_WINDOW: Duration = Duration.ofSeconds(10)
        const val INTERNAL_REVALIDATION_HEADER = "noteTopicInternalRevalidation"
        val NOTE_TOPIC = Regex("^/topic/notes/([0-9A-HJKMNP-TV-Z]{13})$")
        val PRIVATE_TRANSCRIPTION_QUEUE = Regex(
            "^/user/queue/transcription-sessions/" +
                "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/events$",
        )
    }
}

private fun startAfter(delay: Duration, task: () -> Unit) {
    Thread.ofVirtual().name("note-topic-preclose").start {
        Thread.sleep(delay)
        task()
    }
}
