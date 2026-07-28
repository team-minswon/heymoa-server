package com.heymoa.note.presentation.ws

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Lazy
import org.springframework.context.event.EventListener
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.ChannelInterceptor
import org.springframework.messaging.support.MessageBuilder
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal

@Component
class NoteTopicSubscriptionInterceptor(
    private val noteAccessHandler: NoteAccessHandler,
    private val properties: NoteTopicProperties,
    @Lazy @Qualifier("clientInboundChannel") private val clientInboundChannel: MessageChannel,
) : ChannelInterceptor {
    private val log = LoggerFactory.getLogger(javaClass)
    private val lock = Any()
    private val subscriptions = mutableMapOf<SubscriptionKey, NoteSubscription>()

    override fun preSend(message: Message<*>, channel: MessageChannel): Message<*>? {
        val accessor = StompHeaderAccessor.wrap(message)
        return when (accessor.command) {
            StompCommand.SUBSCRIBE -> authorizeSubscribe(message, accessor)

            StompCommand.SEND -> message.takeIf { accessor.destination?.startsWith("/app/") == true }

            StompCommand.MESSAGE -> null

            StompCommand.UNSUBSCRIBE -> {
                if (message.headers[INTERNAL_REVALIDATION_HEADER] != true) {
                    remove(accessor.sessionId, accessor.subscriptionId)
                }
                message
            }

            StompCommand.DISCONNECT -> {
                removeSession(accessor.sessionId)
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
        val snapshot = synchronized(lock) { subscriptions.values.toList() }
        snapshot.groupBy { it.userId to it.noteId }.forEach { (_, userSubscriptions) ->
            val subscription = userSubscriptions.first()
            if (revalidateMembership(subscription.userId, subscription.noteId) == false) {
                userSubscriptions.forEach(::unsubscribeIfCurrent)
            }
        }
    }

    @EventListener
    fun disconnect(event: SessionDisconnectEvent) {
        removeSession(event.sessionId)
    }

    private fun authorizeSubscribe(message: Message<*>, accessor: StompHeaderAccessor): Message<*>? {
        val destination = accessor.destination ?: return null
        if (PRIVATE_TRANSCRIPTION_QUEUE.matches(destination)) return message

        val noteId = NOTE_TOPIC.matchEntire(destination)?.groupValues?.get(1) ?: return null
        val userId = accessor.user?.name?.takeIf { it.isNotBlank() } ?: return null
        val sessionId = accessor.sessionId?.takeIf { it.isNotBlank() } ?: return null
        val subscriptionId = accessor.subscriptionId?.takeIf { it.isNotBlank() } ?: return null
        if (!isMember(userId, noteId)) return null

        val subscription = NoteSubscription(SubscriptionKey(sessionId, subscriptionId), userId, noteId)
        return synchronized(lock) {
            if (subscriptions.containsKey(subscription.key)) return@synchronized null
            if (subscriptions.values.any { it.noteId == noteId && it.key.sessionId == sessionId }) {
                return@synchronized null
            }
            if (subscriptions.values.count { it.noteId == noteId } >= properties.maxSubscribersPerNote) {
                return@synchronized null
            }
            subscriptions[subscription.key] = subscription
            message
        }
    }

    private fun isMember(userId: String, noteId: String): Boolean = try {
        noteAccessHandler.requireNoteMember(userId, noteId)
        true
    } catch (_: Exception) {
        false
    }

    private fun revalidateMembership(userId: String, noteId: String): Boolean? = try {
        noteAccessHandler.requireNoteMember(userId, noteId)
        true
    } catch (exception: Exception) {
        when (exception) {
            is NoteNotFoundException,
            is ProjectNotFoundException,
            is WorkspaceNotFoundException,
            -> false

            else -> {
                log.warn("노트 토픽 멤버십 재검증 실패 — 기존 구독 유지: noteId={}", noteId, exception)
                null
            }
        }
    }

    private fun unsubscribeIfCurrent(subscription: NoteSubscription) {
        synchronized(lock) {
            if (subscriptions[subscription.key] !== subscription) return

            val accessor = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE)
            accessor.sessionId = subscription.key.sessionId
            accessor.subscriptionId = subscription.key.subscriptionId
            accessor.user = Principal { subscription.userId }
            accessor.setHeader(INTERNAL_REVALIDATION_HEADER, true)
            val unsubscribe = MessageBuilder.createMessage(byteArrayOf(), accessor.messageHeaders)
            val sent = try {
                clientInboundChannel.send(unsubscribe)
            } catch (exception: Exception) {
                log.warn(
                    "노트 토픽 구독 해제 전송 실패: noteId={}, sessionId={}",
                    subscription.noteId,
                    subscription.key.sessionId,
                    exception,
                )
                false
            }
            if (sent) {
                subscriptions.remove(subscription.key, subscription)
            }
        }
    }

    private fun remove(sessionId: String?, subscriptionId: String?) {
        if (sessionId == null || subscriptionId == null) return
        synchronized(lock) { subscriptions.remove(SubscriptionKey(sessionId, subscriptionId)) }
    }

    private fun removeSession(sessionId: String?) {
        if (sessionId == null) return
        synchronized(lock) {
            subscriptions.keys.removeAll { it.sessionId == sessionId }
        }
    }

    private data class SubscriptionKey(val sessionId: String, val subscriptionId: String)

    private class NoteSubscription(val key: SubscriptionKey, val userId: String, val noteId: String)

    private companion object {
        const val INTERNAL_REVALIDATION_HEADER = "noteTopicInternalRevalidation"
        val NOTE_TOPIC = Regex("^/topic/notes/([0-9A-HJKMNP-TV-Z]{13})$")
        val PRIVATE_TRANSCRIPTION_QUEUE = Regex(
            "^/user/queue/transcription-sessions/" +
                "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/events$",
        )
    }
}
