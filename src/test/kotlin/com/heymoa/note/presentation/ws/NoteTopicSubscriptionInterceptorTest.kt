package com.heymoa.note.presentation.ws

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.note.presentation.ws.dto.NoteSubscriptionRejectedMessage
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.transcription.presentation.ws.TranscriptionSocketRegistry
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.MessageBuilder
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal
import java.time.Duration
import kotlin.random.Random

class NoteTopicSubscriptionInterceptorTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AC"
        val noteId = "0HZX2K7M9Q4AB"

        /** 키 중복 가드를 겨냥할 때 쓴다 — 노트가 같으면 그다음 가드가 먼저 막는다. */
        val otherNoteId = "0HZX2K7M9Q4AD"

        fun fixture(maxSubscribersPerNote: Int = 100): Fixture {
            val noteAccessHandler = mockk<NoteAccessHandler>()
            every { noteAccessHandler.requireNoteMember(any(), any()) } returns mockk<Note>()
            val channel = CapturingChannel()
            val properties = NoteTopicProperties(
                subscriptionRevalidationInterval = Duration.ofSeconds(30),
                maxSubscribersPerNote = maxSubscribersPerNote,
                outbound = NoteTopicProperties.OutboundProperties(
                    corePoolSize = 2,
                    maxPoolSize = 4,
                    queueCapacity = 1_000,
                ),
            )
            val messagingTemplate = mockk<SimpMessagingTemplate>(relaxed = true)
            val socketRegistry = mockk<TranscriptionSocketRegistry>(relaxed = true)
            val scheduled = mutableListOf<Pair<Duration, () -> Unit>>()
            return Fixture(
                NoteTopicSubscriptionInterceptor(
                    noteAccessHandler,
                    properties,
                    channel,
                    messagingTemplate,
                    socketRegistry,
                    Random(7),
                ) { delay, task -> scheduled += delay to task },
                noteAccessHandler,
                channel,
                messagingTemplate,
                socketRegistry,
                scheduled,
            )
        }

        fun subscribe(sessionId: String, subscriptionId: String): Message<ByteArray> = stompMessage(
            StompCommand.SUBSCRIBE,
            sessionId = sessionId,
            subscriptionId = subscriptionId,
            destination = "/topic/notes/$noteId",
            userId = userId,
        )

        describe("SUBSCRIBE 인가는") {
            it("멤버의 정확한 노트 토픽을 허용한다") {
                val fixture = fixture()
                val message = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )

                fixture.interceptor.preSend(message, fixture.channel) shouldBe message
            }

            it("기존 녹음자 전용 UUID queue만 멤버십 조회 없이 허용한다") {
                val fixture = fixture()
                every { fixture.noteAccessHandler.requireNoteMember(any(), any()) } throws AssertionError(
                    "녹음자 전용 queue는 노트 멤버십을 조회하지 않습니다.",
                )
                val message = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/user/queue/transcription-sessions/550e8400-e29b-41d4-a716-446655440000/events",
                    userId = userId,
                )

                fixture.interceptor.preSend(message, fixture.channel) shouldBe message
            }

            it("노트 구독 거절 사용자 queue를 멤버십 조회 없이 허용한다") {
                val fixture = fixture()
                every { fixture.noteAccessHandler.requireNoteMember(any(), any()) } throws AssertionError(
                    "거절 queue 구독은 노트 멤버십을 조회하지 않습니다.",
                )
                val message = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "feedback-1",
                    destination = NoteSubscriptionRejectedMessage.DESTINATION_WITH_USER,
                    userId = userId,
                )

                fixture.interceptor.preSend(message, fixture.channel) shouldBe message
            }

            it("비멤버의 노트 토픽은 예외나 ERROR 없이 드롭한다") {
                val fixture = fixture()
                every {
                    fixture.noteAccessHandler.requireNoteMember(userId, noteId)
                } throws NoteNotFoundException()
                val message = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )

                fixture.interceptor.preSend(message, fixture.channel) shouldBe null
                fixture.channel.messages shouldHaveSize 0
            }

            it("allow-list 밖의 모든 SUBSCRIBE destination을 드롭한다") {
                val fixture = fixture()
                listOf(
                    "/topic/notes/short",
                    "/topic/notes/$noteId/more",
                    "/topic/other",
                    "/queue/transcription-sessions/550e8400-e29b-41d4-a716-446655440000/events",
                    "/user/queue/transcription-sessions/not-a-uuid/events",
                    "/user/queue/other",
                    null,
                ).forEachIndexed { index, destination ->
                    val message = stompMessage(
                        StompCommand.SUBSCRIBE,
                        sessionId = "session-$index",
                        subscriptionId = "subscription-$index",
                        destination = destination,
                        userId = userId,
                    )

                    fixture.interceptor.preSend(message, fixture.channel) shouldBe null
                }
            }
        }

        describe("SEND destination은") {
            it("기존 전사 application command를 통과시킨다") {
                val fixture = fixture()
                val message = stompMessage(
                    StompCommand.SEND,
                    sessionId = "session-1",
                    destination = "/app/transcription-sessions/$noteId/audio",
                    userId = userId,
                )

                fixture.interceptor.preSend(message, fixture.channel) shouldBe message
            }

            it("broker prefix와 destination 없는 SEND를 조용히 드롭한다") {
                val fixture = fixture()
                listOf(
                    "/topic/notes/$noteId",
                    "/queue/transcription-sessions/events",
                    "/user/queue/transcription-sessions/events",
                    null,
                ).forEach { destination ->
                    val message = stompMessage(
                        StompCommand.SEND,
                        sessionId = "session-1",
                        destination = destination,
                        userId = userId,
                    )

                    fixture.interceptor.preSend(message, fixture.channel) shouldBe null
                }
            }

            it("클라이언트가 보낸 MESSAGE command로 broker destination을 위조할 수 없다") {
                val fixture = fixture()
                val forged = stompMessage(
                    StompCommand.MESSAGE,
                    sessionId = "session-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )

                fixture.interceptor.preSend(forged, fixture.channel) shouldBe null
            }
        }

        describe("노트 토픽 구독 수명은") {
            it("멤버십 재검증은 STOMP heartbeat와 분리된 scheduler를 사용한다") {
                val scheduled = NoteTopicSubscriptionInterceptor::class.java
                    .getDeclaredMethod("revalidateSubscriptions")
                    .getAnnotation(Scheduled::class.java)

                scheduled.scheduler shouldBe "noteTopicRevalidationScheduler"
            }

            it("한 STOMP session이 같은 노트의 구독 슬롯을 중복 점유할 수 없다") {
                val fixture = fixture(maxSubscribersPerNote = 2)
                val first = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                val duplicate = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-2",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                val otherSession = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-2",
                    subscriptionId = "subscription-3",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )

                fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                fixture.interceptor.preSend(duplicate, fixture.channel) shouldBe null
                fixture.interceptor.preSend(otherSession, fixture.channel) shouldBe otherSession
            }

            it("멤버가 아니면 거절을 사용자 queue 로 알린다") {
                val fixture = fixture()
                every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } throws
                    NoteNotFoundException()

                fixture.interceptor.preSend(subscribe("session-1", "subscription-1"), fixture.channel) shouldBe null

                verify(exactly = 1) {
                    fixture.messagingTemplate.convertAndSendToUser(
                        userId,
                        NoteSubscriptionRejectedMessage.DESTINATION,
                        NoteSubscriptionRejectedMessage(
                            noteId = noteId,
                            reason = NoteSubscriptionRejectedMessage.Reason.NOT_MEMBER,
                        ),
                        match<Map<String, Any>> { it["simpSessionId"] == "session-1" },
                    )
                }
            }

            it("구독 순간 멤버십을 못 확인하면 권한 없음이 아니라 다시 되는 거절로 알린다") {
                val fixture = fixture()
                every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } throws
                    IllegalStateException("database unavailable")

                fixture.interceptor.preSend(subscribe("session-1", "subscription-1"), fixture.channel) shouldBe null

                verify(exactly = 1) {
                    fixture.messagingTemplate.convertAndSendToUser(
                        userId,
                        NoteSubscriptionRejectedMessage.DESTINATION,
                        NoteSubscriptionRejectedMessage(
                            noteId = noteId,
                            reason = NoteSubscriptionRejectedMessage.Reason.UNAVAILABLE,
                        ),
                        match<Map<String, Any>> { it["simpSessionId"] == "session-1" },
                    )
                }
            }

            it("상한을 넘어도 거절을 알린다 — 이쪽은 잠시 뒤 다시 되는 거절이다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                fixture.interceptor.preSend(
                    stompMessage(
                        StompCommand.SUBSCRIBE,
                        sessionId = "session-1",
                        subscriptionId = "subscription-1",
                        destination = "/topic/notes/$noteId",
                        userId = userId,
                    ),
                    fixture.channel,
                )

                fixture.interceptor.preSend(
                    stompMessage(
                        StompCommand.SUBSCRIBE,
                        sessionId = "session-2",
                        subscriptionId = "subscription-2",
                        destination = "/topic/notes/$noteId",
                        userId = userId,
                    ),
                    fixture.channel,
                ) shouldBe null

                verify(exactly = 1) {
                    fixture.messagingTemplate.convertAndSendToUser(
                        userId,
                        NoteSubscriptionRejectedMessage.DESTINATION,
                        NoteSubscriptionRejectedMessage(
                            noteId = noteId,
                            reason = NoteSubscriptionRejectedMessage.Reason.TOO_MANY_SUBSCRIBERS,
                        ),
                        match<Map<String, Any>> { it["simpSessionId"] == "session-2" },
                    )
                }
            }

            it("노트별 상한을 넘으면 새 구독을 드롭하고 UNSUBSCRIBE 뒤 자리를 돌려준다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                val second = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-2",
                    subscriptionId = "subscription-2",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )

                fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                fixture.interceptor.preSend(second, fixture.channel) shouldBe null
                fixture.interceptor.preSend(
                    stompMessage(
                        StompCommand.UNSUBSCRIBE,
                        sessionId = "session-1",
                        subscriptionId = "subscription-1",
                    ),
                    fixture.channel,
                )
                fixture.interceptor.preSend(second, fixture.channel) shouldBe second
            }

            it("재검증에서 멤버십을 잃으면 내부 UNSUBSCRIBE를 보내고 상한 자리를 돌려준다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                every {
                    fixture.noteAccessHandler.requireNoteMember(userId, noteId)
                } throws NoteNotFoundException()

                fixture.interceptor.revalidateSubscriptions()

                val unsubscribe = StompHeaderAccessor.wrap(fixture.channel.messages.single())
                unsubscribe.command shouldBe StompCommand.UNSUBSCRIBE
                unsubscribe.sessionId shouldBe "session-1"
                unsubscribe.subscriptionId shouldBe "subscription-1"
                verify(exactly = 1) {
                    fixture.messagingTemplate.convertAndSendToUser(
                        userId,
                        NoteSubscriptionRejectedMessage.DESTINATION,
                        NoteSubscriptionRejectedMessage(
                            noteId = noteId,
                            reason = NoteSubscriptionRejectedMessage.Reason.NOT_MEMBER,
                        ),
                        match<Map<String, Any>> { it["simpSessionId"] == "session-1" },
                    )
                }

                every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } returns mockk<Note>()
                val replacement = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-2",
                    subscriptionId = "subscription-2",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(replacement, fixture.channel) shouldBe replacement
            }

            it("재검증 중 인프라 장애는 기존 구독을 유지한다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                every {
                    fixture.noteAccessHandler.requireNoteMember(userId, noteId)
                } throws IllegalStateException("database unavailable")

                fixture.interceptor.revalidateSubscriptions()

                fixture.channel.messages shouldHaveSize 0
                every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } returns mockk<Note>()
                val replacement = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-2",
                    subscriptionId = "subscription-2",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(replacement, fixture.channel) shouldBe null
            }

            it("연결이 끊기면 그 세션의 모든 노트 토픽 구독 자리를 돌려준다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first

                val event = mockk<SessionDisconnectEvent> {
                    every { sessionId } returns "session-1"
                }
                fixture.interceptor.disconnect(event)

                val replacement = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-2",
                    subscriptionId = "subscription-2",
                    destination = "/topic/notes/$noteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(replacement, fixture.channel) shouldBe replacement
            }

            it("STOMP DISCONNECT 프레임으로도 그 세션의 구독 자리를 돌려준다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = subscribe(sessionId = "session-1", subscriptionId = "subscription-1")
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first

                val disconnect = stompMessage(StompCommand.DISCONNECT, sessionId = "session-1")
                fixture.interceptor.preSend(disconnect, fixture.channel) shouldBe disconnect

                val replacement = subscribe(sessionId = "session-2", subscriptionId = "subscription-2")
                fixture.interceptor.preSend(replacement, fixture.channel) shouldBe replacement
            }

            it("멤버십을 잃었는데 broker가 UNSUBSCRIBE를 거부하면 구독을 유지한다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = subscribe(sessionId = "session-1", subscriptionId = "subscription-1")
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                every {
                    fixture.noteAccessHandler.requireNoteMember(userId, noteId)
                } throws NoteNotFoundException()
                fixture.channel.accepts = false

                fixture.interceptor.revalidateSubscriptions()

                // 전송은 시도했지만 실패했으므로 서버 기록을 지우면 안 된다 — 다음 재검증이 다시 시도한다.
                fixture.channel.messages shouldHaveSize 1
                every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } returns mockk<Note>()
                val other = subscribe(sessionId = "session-2", subscriptionId = "subscription-2")
                fixture.interceptor.preSend(other, fixture.channel) shouldBe null
            }

            it("재검증이 보낸 내부 UNSUBSCRIBE는 그 뒤 들어온 같은 키의 구독을 지우지 않는다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = subscribe(sessionId = "session-1", subscriptionId = "subscription-1")
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                every {
                    fixture.noteAccessHandler.requireNoteMember(userId, noteId)
                } throws NoteNotFoundException()
                fixture.interceptor.revalidateSubscriptions()
                val internalUnsubscribe = fixture.channel.messages.single()

                every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } returns mockk<Note>()
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first

                // 늦게 도착한 내부 UNSUBSCRIBE가 방금 살아난 구독을 evict하면 상한 자리가 두 번 풀린다.
                fixture.interceptor.preSend(internalUnsubscribe, fixture.channel) shouldBe internalUnsubscribe

                val other = subscribe(sessionId = "session-2", subscriptionId = "subscription-2")
                fixture.interceptor.preSend(other, fixture.channel) shouldBe null
            }

            it("노트·프로젝트·워크스페이스가 사라진 경우 모두 구독을 해제한다") {
                listOf(
                    NoteNotFoundException(),
                    ProjectNotFoundException(),
                    WorkspaceNotFoundException(),
                ).forEach { lost ->
                    val fixture = fixture(maxSubscribersPerNote = 1)
                    val first = subscribe(sessionId = "session-1", subscriptionId = "subscription-1")
                    fixture.interceptor.preSend(first, fixture.channel) shouldBe first
                    every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } throws lost

                    fixture.interceptor.revalidateSubscriptions()

                    StompHeaderAccessor.wrap(fixture.channel.messages.single())
                        .command shouldBe StompCommand.UNSUBSCRIBE
                    every { fixture.noteAccessHandler.requireNoteMember(userId, noteId) } returns mockk<Note>()
                    val replacement = subscribe(sessionId = "session-2", subscriptionId = "subscription-2")
                    fixture.interceptor.preSend(replacement, fixture.channel) shouldBe replacement
                }
            }

            it("같은 session·subscription 키로 다른 노트를 SUBSCRIBE하면 드롭한다") {
                // 노트를 바꿔야 키 중복 가드가 하중을 받는다. 같은 노트면 다음 가드(같은 noteId + 같은
                // sessionId)가 먼저 막는다.
                val fixture = fixture()
                val first = subscribe(sessionId = "session-1", subscriptionId = "subscription-1")
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first

                val sameKeyOtherNote = stompMessage(
                    StompCommand.SUBSCRIBE,
                    sessionId = "session-1",
                    subscriptionId = "subscription-1",
                    destination = "/topic/notes/$otherNoteId",
                    userId = userId,
                )
                fixture.interceptor.preSend(sameKeyOtherNote, fixture.channel) shouldBe null
            }

            it("session·subscription 식별자가 없는 UNSUBSCRIBE는 구독을 건드리지 않는다") {
                val fixture = fixture(maxSubscribersPerNote = 1)
                val first = subscribe(sessionId = "session-1", subscriptionId = "subscription-1")
                fixture.interceptor.preSend(first, fixture.channel) shouldBe first

                val orphan = stompMessage(StompCommand.UNSUBSCRIBE, sessionId = "session-1")
                fixture.interceptor.preSend(orphan, fixture.channel) shouldBe orphan

                val other = subscribe(sessionId = "session-2", subscriptionId = "subscription-2")
                fixture.interceptor.preSend(other, fixture.channel) shouldBe null
            }
        }

        // APP-750 ALB 가 60초에 한꺼번에 끊으면 모든 화면이 같은 순간 다시 붙는다. draining 을 보면 먼저 흩어 닫는다
        describe("ALB 가 나를 뺀 것을 보면") {
            it("노트 토픽을 구독한 세션만 10초 창 안에 흩어 닫고 녹음 소켓은 안 닫는다") {
                val fixture = fixture()
                fixture.interceptor.preSend(subscribe("viewer-1", "s-1"), fixture.channel)
                fixture.interceptor.preSend(subscribe("viewer-2", "s-1"), fixture.channel)
                fixture.interceptor.preSend(
                    stompMessage(
                        StompCommand.SUBSCRIBE,
                        sessionId = "viewer-2",
                        subscriptionId = "s-2",
                        destination = "/topic/notes/$otherNoteId",
                        userId = userId,
                    ),
                    fixture.channel,
                )
                fixture.interceptor.preSend(
                    stompMessage(
                        StompCommand.SUBSCRIBE,
                        sessionId = "recorder",
                        subscriptionId = "q-1",
                        destination = "/user/queue/transcription-sessions/550e8400-e29b-41d4-a716-446655440000/events",
                        userId = userId,
                    ),
                    fixture.channel,
                )

                fixture.interceptor.closeSubscribersSpread()

                fixture.scheduled.map { it.first }.forEach {
                    it shouldBeGreaterThanOrEqualTo Duration.ZERO
                    it shouldBeLessThanOrEqualTo Duration.ofSeconds(10)
                }
                verify(exactly = 0) { fixture.socketRegistry.close(any()) }
                fixture.scheduled.forEach { it.second() }
                verify(exactly = 1) { fixture.socketRegistry.close("viewer-1") }
                verify(exactly = 1) { fixture.socketRegistry.close("viewer-2") }
                verify(exactly = 0) { fixture.socketRegistry.close("recorder") }
            }
        }

        describe("빈 식별자는") {
            it("userId·sessionId·subscriptionId 중 하나라도 빈 문자열이면 드롭한다") {
                listOf(
                    Triple("", "session-1", "subscription-1"),
                    Triple(userId, "", "subscription-1"),
                    Triple(userId, "session-1", ""),
                ).forEach { (user, session, subscription) ->
                    val fixture = fixture()
                    val message = stompMessage(
                        StompCommand.SUBSCRIBE,
                        sessionId = session,
                        subscriptionId = subscription,
                        destination = "/topic/notes/$noteId",
                        userId = user,
                    )

                    fixture.interceptor.preSend(message, fixture.channel) shouldBe null
                }
            }
        }
    }) {
    private data class Fixture(
        val interceptor: NoteTopicSubscriptionInterceptor,
        val noteAccessHandler: NoteAccessHandler,
        val channel: CapturingChannel,
        val messagingTemplate: SimpMessagingTemplate,
        val socketRegistry: TranscriptionSocketRegistry,
        val scheduled: MutableList<Pair<Duration, () -> Unit>>,
    )

    private class CapturingChannel : MessageChannel {
        val messages = mutableListOf<Message<*>>()

        /** broker가 프레임을 거부하는 상황을 만듭니다. 예외 없이 false만 돌려주는 경로가 따로 있습니다. */
        var accepts = true

        override fun send(message: Message<*>, timeout: Long): Boolean {
            messages += message
            return accepts
        }
    }

    private companion object {
        fun stompMessage(
            command: StompCommand,
            sessionId: String,
            subscriptionId: String? = null,
            destination: String? = null,
            userId: String? = null,
        ): Message<ByteArray> {
            val accessor = StompHeaderAccessor.create(command)
            accessor.sessionId = sessionId
            accessor.subscriptionId = subscriptionId
            accessor.destination = destination
            accessor.user = userId?.let { Principal { it } }
            return MessageBuilder.createMessage(byteArrayOf(), accessor.messageHeaders)
        }
    }
}
