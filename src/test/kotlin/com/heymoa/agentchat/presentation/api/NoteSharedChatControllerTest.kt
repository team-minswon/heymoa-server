package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.GetNoteSharedChatMessagesService
import com.heymoa.agentchat.application.RelayNoteSharedChatMessageService
import com.heymoa.agentchat.application.dto.AcquiredNoteSharedChatLock
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.common.presentation.api.security.UserPrincipal
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.mock.web.MockHttpServletResponse
import java.time.Instant
import java.util.concurrent.ScheduledExecutorService

class NoteSharedChatControllerTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AB"
        val noteId = "0HZX2K7M9Q4AF"
        val lock = AcquiredNoteSharedChatLock(
            noteId,
            "0HZX2K7M9Q4AG",
            "0HZX2K7M9Q4AH",
            Instant.parse("2026-07-22T00:05:00Z"),
        )

        describe("sendMessage는") {
            it("executor가 거부하면 동기 단계에서 획득한 잠금을 해제한다") {
                val relayService = mockk<RelayNoteSharedChatMessageService>()
                every { relayService.acquireLock(userId, noteId) } returns lock
                every { relayService.releaseLock(userId, lock) } just Runs
                val rejectingExecutor = TaskExecutor { throw TaskRejectedException("동시 스트림 상한 초과") }
                val controller = NoteSharedChatController(
                    mockk<GetNoteSharedChatMessagesService>(),
                    relayService,
                    rejectingExecutor,
                    mockk<ScheduledExecutorService>(),
                )

                controller.sendMessage(
                    UserPrincipal(userId),
                    noteId,
                    SendAgentChatMessageRequest("질문"),
                    MockHttpServletResponse(),
                )

                // 해제하지 않으면 중계가 시작되지도 않은 채 TTL(300초) 동안 노트가 잠긴다.
                verify(exactly = 1) { relayService.releaseLock(userId, lock) }
            }
        }
    })
