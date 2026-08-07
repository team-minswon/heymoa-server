package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AcquiredNoteSharedChatLock
import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.note.application.event.NoteChatLockEvent
import com.heymoa.note.application.event.NoteChatStreamEvent
import com.heymoa.user.application.UserNameHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.springframework.context.ApplicationEventPublisher
import java.time.Instant

/**
 * 스트림이 도는 동안의 **주기 갱신**(`renewIfDue`)만 본다. IT는 첫 쓰기 전 무조건 renew가 세대를
 * now+TTL로 리셋해 버려 이 경로가 어떤 통합 테스트에서도 DB를 치지 않는다 — 60초를 넘기는 스트림은
 * 정상 시나리오이므로 갱신 판정을 여기서 직접 구동한다.
 */
class RelayNoteSharedChatMessageServiceTest :
    DescribeSpec({
        describe("스트림 도중 잠금 갱신") {
            it("갱신 주기가 지나지 않았으면 입력 행마다 갱신하지 않는다") {
                // 첫 쓰기 전 renew가 세대를 now+TTL로 리셋한다 — 그 직후의 입력 행은 아직 주기 밖이다.
                val f = Fixture()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns freshGeneration()
                f.streamLines(3)

                f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }

                // 첫 쓰기 전 1회뿐 — 입력 행 3개는 모두 주기 안이라 DB를 치지 않는다.
                verify(exactly = 1) { f.lockHandler.renew(CHAT_ID, USER_ID, any()) }
            }

            it("갱신 주기가 지났으면 입력 행마다 갱신한다") {
                // 첫 renew가 돌려준 세대가 "획득한 지 갱신 주기가 지난 잠금"이면 다음 입력 행이 갱신 시점이다.
                val f = Fixture()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns staleGeneration()
                f.streamLines(2)

                f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }

                // 첫 쓰기 전 1 + 입력 행 2 = 3. 갱신이 매번 같은(오래된) 세대를 돌려주므로 계속 due다.
                verify(exactly = 3) { f.lockHandler.renew(CHAT_ID, USER_ID, any()) }
            }

            it("주기 갱신이 실패하면(잠금을 뺏겼으면) 중계를 끊는다") {
                val f = Fixture()
                val stale = staleGeneration()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, GENERATION) } returns stale
                every { f.lockHandler.renew(CHAT_ID, USER_ID, stale) } returns null
                f.streamLines(1)

                val thrown = shouldThrow<ChatLockedException> {
                    f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }
                }

                thrown.message shouldBe "입력 잠금이 만료되어 다른 멤버에게 넘어갔습니다."
            }
        }

        describe("취소 신호") {
            it("클라이언트가 끊기면 입력 행에서 중계를 멈추고 갱신된 세대로 잠금을 푼다") {
                val f = Fixture()
                val fresh = freshGeneration()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns fresh
                f.streamLines(1)

                shouldThrow<Exception> {
                    f.service.relay(USER_ID, NOTE_ID, "안녕", lock(), isCancelled = { true }) { _, _ -> }
                }

                // 획득 시 세대로 풀면 갱신 이후에는 세대가 달라 no-op이라 잠금이 TTL까지 남는다.
                verify { f.lockHandler.release(CHAT_ID, USER_ID, fresh) }
            }
        }

        describe("노트 토픽 이벤트") {
            it("잠금 획득과 외부 해제를 발행한다") {
                val f = Fixture()
                every { f.lockHandler.acquire(USER_ID, NOTE_ID) } returns acquiredChat()

                f.service.acquireLock(USER_ID, NOTE_ID)
                f.service.releaseLock(USER_ID, lock())

                f.publishedEvents.shouldContainExactly(
                    NoteChatLockEvent(NOTE_ID, CHAT_ID, USER_ID),
                    NoteChatLockEvent(NOTE_ID, CHAT_ID, null),
                )
            }

            it("token과 message_end만 발행하고 승인 이벤트는 발행하지 않는다") {
                val f = Fixture()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns freshGeneration()
                f.streamEvents(
                    "token" to """{"delta":"안"}""",
                    "tool_approval_request" to """{"approvalId":"a1"}""",
                    "tool_approval_resolved" to """{"approvalId":"a1"}""",
                    "tool_call_result" to """{"toolCallId":"t1"}""",
                    "message_end" to """{"messageId":"m1","content":"안"}""",
                )

                f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }

                f.publishedEvents.shouldContainExactly(
                    NoteChatStreamEvent(NOTE_ID, "token", """{"delta":"안"}"""),
                    NoteChatLockEvent(NOTE_ID, CHAT_ID, null),
                    NoteChatStreamEvent(NOTE_ID, "message_end", """{"messageId":"m1","content":"안"}"""),
                )
            }

            it("message_end 없는 중단도 잠금 해제로 알리고 발행 실패가 원래 예외를 덮지 않는다") {
                val f = Fixture()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns freshGeneration()
                every {
                    f.eventPublisher.publishEvent(any<NoteChatLockEvent>())
                } answers {
                    f.publishedEvents += firstArg<NoteChatLockEvent>()
                    throw IllegalStateException("발행 실패")
                }
                f.streamFailure(AgentChatStreamException("원래 스트림 오류"))

                val thrown = shouldThrow<AgentChatStreamException> {
                    f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }
                }

                thrown.message shouldBe "원래 스트림 오류"
                f.publishedEvents.shouldContainExactly(NoteChatLockEvent(NOTE_ID, CHAT_ID, null))
            }

            it("세대 불일치로 잠금을 해제하지 못하면 다른 사용자의 잠금을 해제했다고 발행하지 않는다") {
                val f = Fixture()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns freshGeneration()
                every { f.lockHandler.release(CHAT_ID, USER_ID, any()) } returns false
                f.streamFailure(AgentChatStreamException("중단"))

                shouldThrow<AgentChatStreamException> {
                    f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }
                }

                f.publishedEvents shouldBe emptyList()
            }

            it("잠금 획득 이벤트 발행 실패는 획득 결과를 바꾸지 않는다") {
                val f = Fixture()
                every { f.lockHandler.acquire(USER_ID, NOTE_ID) } returns acquiredChat()
                every {
                    f.eventPublisher.publishEvent(any<NoteChatLockEvent>())
                } answers {
                    f.publishedEvents += firstArg<NoteChatLockEvent>()
                    throw IllegalStateException("발행 실패")
                }

                f.service.acquireLock(USER_ID, NOTE_ID) shouldBe lock()
                f.publishedEvents.shouldContainExactly(NoteChatLockEvent(NOTE_ID, CHAT_ID, USER_ID))
            }
        }
    }) {
    /** 테스트마다 새로 만든다 — spec 본문에서 한 번 만들면 호출 기록이 테스트 간에 누적된다. */
    private class Fixture {
        val lockHandler = mockk<NoteSharedChatLockHandler>()
        private val dispatchHandler = mockk<DispatchAgentChatHandler>()
        private val toolApprovalEventHandler = mockk<ToolApprovalEventHandler>(relaxed = true)
        val eventPublisher = mockk<ApplicationEventPublisher>()
        val publishedEvents = mutableListOf<Any>()
        val service: RelayNoteSharedChatMessageService

        init {
            val userNameHandler = mockk<UserNameHandler>()
            val toolCredentialsHandler = mockk<ToolCredentialsHandler>()
            every { userNameHandler.requireName(USER_ID) } returns "테스터"
            every { toolCredentialsHandler.buildForWorkspace(WORKSPACE_ID) } returns
                ToolCredentialsResult(emptyMap())
            every { lockHandler.release(any(), any(), any()) } returns true
            every {
                toolApprovalEventHandler.handle(any(), any(), any(), any(), any(), any(), any())
            } returns null
            every { toolApprovalEventHandler.extractToolCallId(any(), any()) } returns null
            every { eventPublisher.publishEvent(any<Any>()) } answers {
                publishedEvents += firstArg<Any>()
            }
            service = RelayNoteSharedChatMessageService(
                lockHandler,
                userNameHandler,
                toolCredentialsHandler,
                mockk(relaxed = true),
                toolApprovalEventHandler,
                dispatchHandler,
                eventPublisher,
                mockk(relaxed = true),
            )
        }

        /** onLine을 [lines]번 부르고 끝나는 upstream. 최종 ASSISTANT 응답은 없다(null). */
        fun streamLines(lines: Int) {
            every {
                dispatchHandler.stream(any(), any(), any(), any(), any(), any(), any(), any(), any())
            } answers {
                val onLine = arg<() -> Unit>(7)
                repeat(lines) { onLine() }
                null
            }
        }

        fun streamEvents(vararg events: Pair<String, String>) {
            every {
                dispatchHandler.stream(any(), any(), any(), any(), any(), any(), any(), any(), any())
            } answers {
                val onEvent = arg<(String, String) -> Unit>(8)
                events.forEach { (name, data) -> onEvent(name, data) }
                null
            }
        }

        fun streamFailure(exception: RuntimeException) {
            every {
                dispatchHandler.stream(any(), any(), any(), any(), any(), any(), any(), any(), any())
            } throws exception
        }
    }

    companion object {
        private const val USER_ID = "0K9GVJT2C4U01"
        private const val CHAT_ID = "0K9GVJT2C4C01"
        private const val NOTE_ID = "0K9GVJT2C4N01"
        private const val WORKSPACE_ID = "0K9GVJT2C4W01"
        private val GENERATION: Instant = Instant.now().plusSeconds(NoteSharedChatLockHandler.LOCK_TTL_SECONDS)

        private fun lock() = AcquiredNoteSharedChatLock(NOTE_ID, CHAT_ID, WORKSPACE_ID, GENERATION)

        private fun acquiredChat() = mockk<NoteSharedChat> {
            every { id } returns CHAT_ID
            every { workspaceId } returns WORKSPACE_ID
            every { lockExpiresAt } returns GENERATION
        }

        /** 방금 갱신된 잠금 세대 — 다음 입력 행은 아직 갱신 주기 안이다. */
        private fun freshGeneration(): Instant = Instant.now().plusSeconds(NoteSharedChatLockHandler.LOCK_TTL_SECONDS)

        /** 갱신 주기(60초)를 막 넘긴 잠금 세대 — 다음 입력 행이 갱신 시점이 된다. */
        private fun staleGeneration(): Instant = Instant.now().plusSeconds(
            NoteSharedChatLockHandler.LOCK_TTL_SECONDS -
                NoteSharedChatLockHandler.LOCK_RENEW_INTERVAL_SECONDS - 1,
        )
    }
}
