package com.heymoa.note.presentation.ws

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.MessageBuilder
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.security.Principal
import java.time.Duration

class NoteTopicSubscriptionInterceptorTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AC"
        val noteId = "0HZX2K7M9Q4AB"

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
            return Fixture(
                NoteTopicSubscriptionInterceptor(noteAccessHandler, properties, channel),
                noteAccessHandler,
                channel,
            )
        }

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
        }
    }) {
    private data class Fixture(
        val interceptor: NoteTopicSubscriptionInterceptor,
        val noteAccessHandler: NoteAccessHandler,
        val channel: CapturingChannel,
    )

    private class CapturingChannel : MessageChannel {
        val messages = mutableListOf<Message<*>>()

        override fun send(message: Message<*>, timeout: Long): Boolean {
            messages += message
            return true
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
