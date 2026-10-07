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

/**
 * 노트 토픽 STOMP 프레임의 문지기. 클라이언트가 보낼 수 있는 명령을 거르고, 노트 토픽 구독을
 * 멤버에게만 허락하고, 허락한 구독을 주기적으로 다시 확인한다.
 */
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

    /** 이 인스턴스가 허락한 노트 토픽 구독 수. 게이지가 읽는다. */
    val activeSubscriptions: Int get() = subscriptions.size()

    /** 재검증 실패가 같은 유형으로 이어지면 처음 한 줄만 남긴다. 성공하면 지운다. */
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
                // 판정을 못 했으면 기존 구독을 유지한다. 구독마다 줄을 남기면 DB 장애 동안 주기마다 쌓이므로 tick 당 한 줄로 모은다.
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

    /**
     * ALB 가 60초 뒤 한꺼번에 끊으면 모든 화면이 같은 순간 다시 붙는다. 그 전에 세션마다 [PRECLOSE_WINDOW] 안 난수 뒤
     * 소켓을 닫아 새 태스크로 흩어 붙게 한다. 녹음 소켓은 노트 토픽을 구독하지 않아 여기 없다 — 녹음은 드레인이 따로 옮긴다.
     */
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

        // 모양이 안 맞는 프레임은 조용히 버린다. 보낸 쪽이 우리 클라이언트가 아니거나 버그이고,
        // userId 가 없으면 거절을 보낼 queue 도 없다.
        val noteId = NOTE_TOPIC.matchEntire(destination)?.groupValues?.get(1) ?: return null
        val userId = accessor.user?.name?.takeIf { it.isNotBlank() } ?: return null
        val sessionId = accessor.sessionId?.takeIf { it.isNotBlank() } ?: return null
        val subscriptionId = accessor.subscriptionId?.takeIf { it.isNotBlank() } ?: return null
        val member = try {
            isMember(userId, noteId)
        } catch (e: Exception) {
            // 재시도 사유(UNAVAILABLE)로 거절한다. 권한 없음으로 알리면 화면이 목록으로 쫓겨난다. 판정을 못 했을 뿐이라 다시 되는 사유로 답한다.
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

    /**
     * 노트·프로젝트·워크스페이스 멤버십이 없으면 false. 그 밖의 예외(DB 장애 등)는 판정이 아니므로
     * 그대로 던진다 — 구독과 재검증이 각자 다르게 접는다.
     */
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

    /**
     * 거절을 사용자에게 알리고 프레임은 버린다. 보내다 실패해도 거절은 그대로다.
     *
     * 사용자 전체 탭에 방송하면 같은 노트를 구독한 다른 탭이 자기 거절로 오인한다. SUBSCRIBE 를
     * 보낸 소켓 세션으로만 돌려준다.
     */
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
        /** ALB 해제 지연 60초 안에서 드레인 주기(5초)와 소켓 닫기 유예(0.5초)를 빼고도 넉넉하다. */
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
