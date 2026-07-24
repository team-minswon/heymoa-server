package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AcquiredNoteSharedChatLock
import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.domain.AgentChatKind
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.user.application.UserNameHandler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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

        describe("agent profile 구분") {
            it("공유 챗봇 요청은 chatKind를 SHARED로 실어 보낸다") {
                // scope=NOTE만으로는 노트 스코프 개인 챗봇과 갈리지 않는다 — 둘 다 NOTE로 온다.
                val f = Fixture()
                every { f.lockHandler.renew(CHAT_ID, USER_ID, any()) } returns freshGeneration()
                f.streamLines(0)

                f.service.relay(USER_ID, NOTE_ID, "안녕", lock()) { _, _ -> }

                verify {
                    f.dispatchHandler.stream(
                        CHAT_ID,
                        AgentChatScope.NOTE,
                        AgentChatKind.SHARED,
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                        any(),
                    )
                }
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
    }) {
    /** 테스트마다 새로 만든다 — spec 본문에서 한 번 만들면 호출 기록이 테스트 간에 누적된다. */
    private class Fixture {
        val lockHandler = mockk<NoteSharedChatLockHandler>()
        val dispatchHandler = mockk<DispatchAgentChatHandler>()
        val service: RelayNoteSharedChatMessageService

        init {
            val userNameHandler = mockk<UserNameHandler>()
            val toolCredentialsHandler = mockk<ToolCredentialsHandler>()
            every { userNameHandler.requireName(USER_ID) } returns "테스터"
            every { toolCredentialsHandler.buildForWorkspace(WORKSPACE_ID) } returns
                ToolCredentialsResult(emptyMap())
            every { lockHandler.release(any(), any(), any()) } returns Unit
            service = RelayNoteSharedChatMessageService(
                lockHandler,
                userNameHandler,
                toolCredentialsHandler,
                mockk(relaxed = true),
                mockk(relaxed = true),
                dispatchHandler,
            )
        }

        /** onLine을 [lines]번 부르고 끝나는 upstream. 최종 ASSISTANT 응답은 없다(null). */
        fun streamLines(lines: Int) {
            every {
                dispatchHandler.stream(any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
            } answers {
                val onLine = arg<() -> Unit>(8)
                repeat(lines) { onLine() }
                null
            }
        }
    }

    companion object {
        private const val USER_ID = "0K9GVJT2C4U01"
        private const val CHAT_ID = "0K9GVJT2C4C01"
        private const val NOTE_ID = "0K9GVJT2C4N01"
        private const val WORKSPACE_ID = "0K9GVJT2C4W01"
        private val GENERATION: Instant = Instant.now().plusSeconds(NoteSharedChatLockHandler.LOCK_TTL_SECONDS)

        private fun lock() = AcquiredNoteSharedChatLock(CHAT_ID, WORKSPACE_ID, GENERATION)

        /** 방금 갱신된 잠금 세대 — 다음 입력 행은 아직 갱신 주기 안이다. */
        private fun freshGeneration(): Instant = Instant.now().plusSeconds(NoteSharedChatLockHandler.LOCK_TTL_SECONDS)

        /** 갱신 주기(60초)를 막 넘긴 잠금 세대 — 다음 입력 행이 갱신 시점이 된다. */
        private fun staleGeneration(): Instant = Instant.now().plusSeconds(
            NoteSharedChatLockHandler.LOCK_TTL_SECONDS -
                NoteSharedChatLockHandler.LOCK_RENEW_INTERVAL_SECONDS - 1,
        )
    }
}
